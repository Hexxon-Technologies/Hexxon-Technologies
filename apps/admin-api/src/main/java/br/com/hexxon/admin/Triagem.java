package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static org.springframework.http.HttpStatus.*;
import static br.com.hexxon.admin.Qualidade.exigir;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/assistente")
class Triagem {
    private final PortalCliente portal;
    private final RotinasLabs rotinas;
    private final Qualidade cq;
    private final Assistencia eventos;
    private final JdbcClient db;

    Triagem(PortalCliente portal,RotinasLabs rotinas,Qualidade cq,Assistencia eventos,JdbcClient db) {
        this.portal=portal;
        this.rotinas=rotinas;
        this.cq=cq;
        this.eventos=eventos;
        this.db=db;
    }

    record Lote(UUID unidade,UUID referencia,List<Qualidade.Entrada> linhas) {}
    record Chave(LocalDate data,String rodada) {}
    record Aviso(int linha,boolean erro,String motivo) {}
    record Previa(int total,int erros,int revisar,int prontidao,boolean sobreposicao,List<Aviso> avisos) {}

    @PostMapping("/validar-lote")
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public Previa validar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                          @RequestBody Lote lote) {
        var c=rotinas.qualidade(conta,vinculo,lote.unidade(),"importar_cq");
        var r=cq.buscar(conta,vinculo,lote.unidade(),lote.referencia());
        exigir(r.ativo() && r.conjunto()==null,"Escolha uma referência ativa para importação individual.");
        var linhas=lote.linhas();
        exigir(linhas!=null && !linhas.isEmpty() && linhas.size()<=500,"Envie entre 1 e 500 linhas.");
        // O índice de unicidade reserva a primeira versão, mesmo após anulação.
        var existentes=new HashSet<>(db.sql("""
            SELECT data,lower(rodada) rodada FROM labs.cq_leitura WHERE referencia=? AND revisao=1
            """).param(r.id()).query(Chave.class).list());
        var vistos=new HashMap<Chave,Integer>();
        var avisos=new ArrayList<Aviso>();
        int erros=0;
        for (int i=0;i<linhas.size();i++) {
            var l=linhas.get(i);
            int linha=i+2;
            try {
                Qualidade.conferirLinha(r,l);
                var chave=new Chave(l.data(),l.rodada().strip().toLowerCase(Locale.ROOT));
                exigir(!existentes.contains(chave),"Rodada já registrada nesta data.");
                var primeira=vistos.putIfAbsent(chave,linha);
                exigir(primeira==null,"Rodada repetida no arquivo. Confira a linha "+primeira+".");
                var motivo=conferencia(r,l);
                if (motivo!=null) avisos.add(new Aviso(linha,false,motivo));
            } catch (Falha f) {
                erros++;
                avisos.add(new Aviso(linha,true,f.getMessage()));
            }
        }
        eventos.registrar(c,lote.unidade(),r.id(),"lote","consulta");
        int n=linhas.size();
        return new Previa(n,erros,avisos.size()-erros,100*(n-avisos.size())/n,r.conflito(),avisos);
    }

    // Apenas comparação individual com o cadastro, sem prever uma decisão de Westgard.
    private static String conferencia(Qualidade.Referencia r,Qualidade.Entrada l) {
        var v=l.valor();
        return switch (r.modo()) {
            case "desvio" -> Math.abs(Qualidade.z(r,v))>2?"Resultado a mais de 2 DP do alvo. Confira valor e unidade.":null;
            case "intervalo" -> v.compareTo(r.minimo())<0 || v.compareTo(r.maximo())>0?"Valor fora da faixa cadastrada.":null;
            case "percentual" -> v.subtract(r.alvo()).abs().movePointRight(2).compareTo(r.alvo().multiply(r.percentual()))>0?
                "Valor fora da tolerância cadastrada.":null;
            case "texto" -> !r.esperado().equalsIgnoreCase(l.observado().strip())?"Resultado diferente do esperado.":null;
            default -> throw new Falha(BAD_REQUEST,"Confira o tipo de referência.");
        };
    }

    record Consulta(UUID unidade,String area,Integer dias) {}
    record Padrao(String nome,String prioridade,int sequencia,double ultimoZ,Assistencia.Ajuste ajuste) {}
    record Alerta(UUID referencia,String nome,String nivel,String lote,String equipamento,LocalDate ultima,Padrao padrao) {}
    record Analise(LocalDate inicio,LocalDate fim,int avaliadas,int insuficientes,int rejeitadas,int total,List<Alerta> alertas) {}

    static Padrao detectar(double[] z) {
        if (z.length<6) return null;
        var ajuste=Assistencia.ajustar(z);
        if (ajuste==null) return null;
        int n=z.length,seq=0;
        double ultimo=z[n-1];
        while (seq<n && z[n-1-seq]*ultimo>0) seq++;
        if (seq>=10) return null;
        var delta=Math.abs(ajuste.inclinacao())*(n-1);
        boolean deriva=delta>=2 && ajuste.r2()>=0.5;
        if (!deriva && seq<6) return null;
        String nome=deriva?(ajuste.inclinacao()>0?"Deriva ascendente":"Deriva descendente"):
            seq>=8?"Deslocamento":"Sequência do mesmo lado";
        boolean alta=seq>=8 || delta>=3 || Math.abs(ultimo)>=2.5;
        return new Padrao(nome,alta?"Alta":"Média",seq,ultimo,ajuste);
    }

    @PostMapping("/deriva")
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public Analise deriva(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                           @RequestBody Consulta d) {
        var c=rotinas.qualidade(conta,vinculo,d.unidade());
        int dias=d.dias()==null?14:d.dias();
        exigir(d.area()!=null && Qualidade.AREAS.contains(d.area()) && dias>=1 && dias<=90,"Confira área e período de 1 a 90 dias.");
        var hoje=LocalDate.now();
        var inicio=hoje.minusDays(dias-1);
        var alertas=new ArrayList<Alerta>();
        int avaliadas=0,curtas=0,rejeitadas=0;
        for (var item:cq.seriesZ(conta,vinculo,d.unidade(),d.area(),inicio,hoje).entrySet()) {
            var r=item.getKey();
            if (!r.ativo()) continue;
            var serie=item.getValue();
            var pontos=serie.subList(Math.max(0,serie.size()-60),serie.size());
            if (pontos.stream().anyMatch(x->"REPROVADO".equals(x.status()))) { rejeitadas++; continue; }
            if (pontos.size()<6) { curtas++; continue; }
            avaliadas++;
            var padrao=detectar(pontos.stream().mapToDouble(Qualidade.Resultado::z).toArray());
            if (padrao!=null) alertas.add(new Alerta(r.id(),r.nome(),r.nivel(),r.lote(),r.equipamento(),
                pontos.getLast().atual().data(),padrao));
        }
        alertas.sort(Comparator.comparing((Alerta a)->a.padrao().prioridade())
            .thenComparing(Alerta::ultima,Comparator.reverseOrder()).thenComparing(Alerta::nome));
        eventos.registrar(c,d.unidade(),d.unidade(),"deriva","consulta");
        return new Analise(inicio,hoje,avaliadas,curtas,rejeitadas,alertas.size(),alertas.stream().limit(50).toList());
    }

    record Prioridade(String rotina,String prioridade,String nome,String codigo,LocalDate data,String motivo,
                      String area,UUID referencia) {}
    record Fila(LocalDate hoje,List<Prioridade> itens) {}
    record Prazo(String nome,String codigo,LocalDate prazo) {}

    @PostMapping("/prioridades")
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public Fila prioridades(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                            @RequestBody Consulta d) {
        var area=portal.area(conta,vinculo);
        var c=area.contexto();
        var modulos=area.modulosLabs();
        if (modulos.isEmpty()) throw new Falha(FORBIDDEN,"Labs indisponível para este vínculo.");
        rotinas.validarUnidade(rotinas.unidades(c),d.unidade());
        exigir(d.area()==null || Qualidade.AREAS.contains(d.area()),"Confira a área de CQ.");
        var hoje=LocalDate.now();
        var lista=new ArrayList<Prioridade>();
        for (var rotina:List.of("reagentes","equipamentos")) {
            boolean estoque=rotina.equals("reagentes");
            if (!modulos.contains(estoque?"estoque_reagentes":"manutencao_temperaturas")) continue;
            var prazos=db.sql("""
                SELECT nome,codigo,prazo FROM labs.registro WHERE organizacao_id=? AND unidade_id=?
                AND rotina=? AND NOT encerrado AND prazo<=?
                AND CASE WHEN rotina='reagentes' THEN saldo>0 OR em_uso>0 ELSE NOT manutencao_anulada END
                ORDER BY prazo,nome,codigo,id
                """).params(c.organizacaoId(),d.unidade(),rotina,hoje.plusDays(30)).query(Prazo.class).list();
            for (var p:prazos) {
                boolean atraso=p.prazo().isBefore(hoje);
                boolean alta=estoque?!p.prazo().isAfter(hoje.plusDays(7)):atraso;
                String motivo=estoque?(atraso?"Lote vencido com saldo":"Validade do lote"):
                    (atraso?"Manutenção em atraso":"Manutenção prevista");
                lista.add(new Prioridade(rotina,alta?"Alta":"Média",p.nome(),p.codigo(),p.prazo(),motivo,null,null));
            }
        }
        if (modulos.contains("controle_qualidade") && area.permissoes().contains("consultar_cq")) {
            cq.seriesZ(conta,vinculo,d.unidade(),d.area(),hoje.minusDays(6),hoje).forEach((r,linhas)->{
                for (var x:linhas) if (!x.sinais().isEmpty()) {
                    var l=x.atual();
                    lista.add(new Prioridade("qualidade","REPROVADO".equals(x.status())?"Alta":"Média",
                        r.nome()+" · "+r.nivel(),r.lote(),l.data(),l.rodada()+" · "+String.join(", ",x.sinais()),r.area(),r.id()));
                }
            });
        }
        lista.sort(Comparator.comparing(Prioridade::prioridade).thenComparing(Prioridade::data)
            .thenComparing(Prioridade::nome));
        eventos.registrar(c,d.unidade(),d.unidade(),"prioridades","consulta");
        return new Fila(hoje,lista);
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> falha(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));
    }
}
