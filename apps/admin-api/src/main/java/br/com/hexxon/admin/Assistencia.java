package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs")
class Assistencia {
    private final JdbcClient db;
    private final RotinasLabs rotinas;
    private final Qualidade qualidade;

    Assistencia(JdbcClient db,RotinasLabs rotinas,Qualidade qualidade) {
        this.db=db;
        this.rotinas=rotinas;
        this.qualidade=qualidade;
    }

    record Leitura(UUID evento,List<LeitorVisor.Candidato> sugestoes,boolean divergencia) {}
    record Recorte(UUID unidade,UUID referencia,LocalDate inicio,LocalDate fim,List<Qualidade.RevisaoItem> versoes) {}
    record Ajuste(int amostras,double inclinacao,double r2) {}
    record Frequencia(String regra,int ocorrencias,LocalDate ultima) {}
    record Resumo(int medicoes,int sinalizadas,int pendentes,LocalDate primeira,LocalDate ultima,
                  List<Frequencia> sinais,Ajuste tendencia) {}

    UUID registrar(PortalCliente.Contexto c,UUID unidade,UUID alvo,String recurso,String resultado) {
        return db.sql("""
            INSERT INTO labs.assistencia_evento(organizacao_id,unidade_id,vinculo_id,alvo,recurso,resultado)
            VALUES (?,?,?,?,?,?) RETURNING id
            """).params(c.organizacaoId(),unidade,c.vinculoId(),alvo,recurso,resultado).query(UUID.class).single();
    }

    @PostMapping(path="/temperatura/ler-visor",consumes="application/json")
    public Leitura ler(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                       @RequestBody LeitorVisor.Imagem foto) {
        var c=rotinas.acesso(conta,vinculo,"temperatura");
        rotinas.validarUnidade(rotinas.unidades(c),foto.unidade());
        if (!db.sql("SELECT EXISTS(SELECT FROM labs.temperatura_ponto WHERE organizacao_id=? AND unidade_id=? AND id=?)")
                .params(c.organizacaoId(),foto.unidade(),foto.ponto()).query(Boolean.class).single())
            throw new Falha(NOT_FOUND,"Escolha um ponto desta unidade.");
        var valores=LeitorVisor.ler(foto);
        var evento=registrar(c,foto.unidade(),foto.ponto(),"visor_"+foto.lado(),valores.sugestoes().isEmpty()?"sem_leitura":"sugestao");
        return new Leitura(evento,valores.sugestoes(),valores.divergencia());
    }

    @PostMapping(path="/cq/analisar",consumes="application/json")
    public Resumo analisar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                           @RequestBody Recorte recorte) {
        var c=rotinas.qualidade(conta,vinculo,recorte.unidade());
        var linhas=qualidade.serie(conta,vinculo,recorte.unidade(),recorte.referencia(),
            recorte.inicio(),recorte.fim()).resultados();
        conferir(linhas,recorte);
        var contagens=new LinkedHashMap<String,Frequencia>();
        int sinalizadas=0,pendentes=0;
        for (var linha:linhas) {
            if (!linha.sinais().isEmpty()) sinalizadas++;
            if (linha.pendente()) pendentes++;
            for (var nome:linha.sinais()) {
                var antes=contagens.get(nome);
                contagens.put(nome,new Frequencia(nome,antes==null?1:antes.ocorrencias()+1,linha.atual().data()));
            }
        }
        var ultimas=linhas.subList(Math.max(0,linhas.size()-20),linhas.size());
        var ajuste=ultimas.stream().anyMatch(x->x.atual().valor()==null)?null:
            ajustar(ultimas.stream().mapToDouble(x->x.atual().valor().doubleValue()).toArray());
        registrar(c,recorte.unidade(),recorte.referencia(),"serie_cq","resumo");
        return new Resumo(linhas.size(),sinalizadas,pendentes,linhas.getFirst().atual().data(),
            linhas.getLast().atual().data(),List.copyOf(contagens.values()),ajuste);
    }

    static void conferir(List<Qualidade.Resultado> linhas,Recorte recorte) {
        if (!linhas.stream().map(x->new Qualidade.RevisaoItem(x.atual().id(),x.atual().revisao()))
                .toList().equals(recorte.versoes()))
            throw new Falha(CONFLICT,"A série mudou. Atualize as medições antes de analisar.");
        Qualidade.exigir(!linhas.isEmpty(),"Nenhuma medição ativa para analisar.");
    }

    // Regressão linear por ordem de medição. Não extrapola datas nem altera o motor de CQ.
    static Ajuste ajustar(double[] y) {
        if (y.length<5 || Arrays.stream(y).anyMatch(v->!Double.isFinite(v))) return null;
        double xMedio=(y.length-1)/2.0,media=Arrays.stream(y).average().orElseThrow();
        double xx=0,yy=0,xy=0;
        for (int i=0;i<y.length;i++) {
            double dx=i-xMedio,dy=y[i]-media;
            xx+=dx*dx;
            yy+=dy*dy;
            xy+=dx*dy;
        }
        double inclinacao=xy/xx,r2=yy==0?0:Math.min(1,xy*xy/(xx*yy));
        return Double.isFinite(inclinacao) && Double.isFinite(r2)?new Ajuste(y.length,inclinacao,r2):null;
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> falha(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));
    }
}
