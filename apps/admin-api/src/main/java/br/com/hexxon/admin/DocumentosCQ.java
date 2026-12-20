package br.com.hexxon.admin;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import static org.springframework.http.HttpStatus.*;
import static br.com.hexxon.admin.Qualidade.*;
import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import br.com.hexxon.admin.PortalCliente.Conta;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/cq")
class DocumentosCQ {
    private final JdbcClient db;
    private final RotinasLabs rotinas;
    private final Qualidade qualidade;
    private final ObjectMapper json;

    DocumentosCQ(JdbcClient db,RotinasLabs rotinas,Qualidade qualidade,ObjectMapper json) {
        this.db=db;
        this.rotinas=rotinas;
        this.qualidade=qualidade;
        this.json=json;
    }

    record Observacoes(BigDecimal leucocitos,BigDecimal hemacias,String bacterias,String epiteliais,
                       String muco,String cristais,String outros) {}
    record EntradaSedimento(LocalDate data,String codigo,String primeiro,String segundo,Observacoes a,Observacoes b,
                            BigDecimal limite,String acao,String nota) {}
    record Item(String nome,String a,String b,Double cv,boolean divergente) {}
    record Sedimento(UUID id,LocalDate data,String codigo,String primeiro,String segundo,BigDecimal limite,
                     Item[] itens,String acao,String nota,String autor,OffsetDateTime criadoEm) {}

    private static String normalizar(String s) {
        return Normalizer.normalize(s.toUpperCase(Locale.ROOT),Normalizer.Form.NFD).replaceAll("\\p{M}","");
    }
    private static Item qualitativo(String nome,String a,String b) {
        a=texto(a,80,true);
        b=texto(b,80,true);
        return new Item(nome,a,b,null,!normalizar(a).equals(normalizar(b)));
    }
    private static Item contagem(String nome,BigDecimal a,BigDecimal b,BigDecimal limite) {
        exigir(numero(a) && numero(b) && a.signum()>=0 && b.signum()>=0,"Confira as duas contagens de "+nome+".");
        double x=a.doubleValue(),y=b.doubleValue();
        double cv=x+y==0?0:Math.round(Math.abs(x-y)/Math.sqrt(2)/((x+y)/2)*100*100)/100.0;
        return new Item(nome,a.toPlainString(),b.toPlainString(),cv,cv>limite.doubleValue());
    }

    @PostMapping("/sedimentos")
    @Transactional
    public Map<String,UUID> salvar(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                                  @RequestParam UUID unidade,@RequestBody EntradaSedimento f) throws JsonProcessingException {
        var c=rotinas.qualidade(conta,vinculo,unidade,"registrar_cq");
        exigir(dataValida(f.data()) && !f.data().isAfter(LocalDate.now()),"Confira a data da ficha.");
        var codigo=texto(f.codigo(),60,true).toUpperCase(Locale.ROOT);
        var primeiro=texto(f.primeiro(),100,true);
        var segundo=texto(f.segundo(),100,true);
        exigir(!normalizar(primeiro).equals(normalizar(segundo)),"Informe dois analistas distintos.");
        var limite=f.limite()==null?BigDecimal.valueOf(20):f.limite();
        exigir(numero(limite) && limite.signum()>0,"Confira o limite de CV.");
        var a=f.a();
        var b=f.b();
        exigir(a!=null && b!=null,"Informe ambas as leituras.");
        var itens=List.of(contagem("Leucócitos",a.leucocitos(),b.leucocitos(),limite),
            contagem("Hemácias",a.hemacias(),b.hemacias(),limite),
            qualitativo("Bactérias",a.bacterias(),b.bacterias()),
            qualitativo("Células epiteliais",a.epiteliais(),b.epiteliais()),
            qualitativo("Filamentos de muco",a.muco(),b.muco()),
            qualitativo("Cristais",a.cristais(),b.cristais()),
            qualitativo("Outros",a.outros(),b.outros()));
        var acao=texto(f.acao(),500,false);
        exigir(!acao.isBlank() || itens.stream().noneMatch(Item::divergente),"Registre a ação corretiva para a divergência.");
        var id=db.sql("""
            INSERT INTO labs.cq_sedimento(organizacao_id,unidade_id,vinculo_id,data,codigo,primeiro,segundo,
                limite,itens,acao,nota) VALUES (?,?,?,?,?,?,?,?,?::jsonb,?,?)
            ON CONFLICT (unidade_id,data,codigo) DO NOTHING RETURNING id
            """).params(c.organizacaoId(),unidade,vinculo,f.data(),codigo,primeiro,segundo,limite,
                json.writeValueAsString(itens),acao,texto(f.nota(),500,false)).query(UUID.class).optional()
            .orElseThrow(()->new Falha(CONFLICT,"Já existe uma ficha para esta data e código."));
        return Map.of("ficha",id);
    }

    @GetMapping("/sedimentos")
    public List<Sedimento> sedimentos(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
            @RequestParam UUID unidade,@RequestParam(required=false) LocalDate inicio,@RequestParam(required=false) LocalDate fim) {
        var c=rotinas.qualidade(conta,vinculo,unidade);
        exigir(inicio==null || fim==null || !fim.isBefore(inicio),"Período inválido.");
        return db.sql("""
            SELECT s.*,p.identidade autor FROM labs.cq_sedimento s
            JOIN admin.vinculo v ON v.id=s.vinculo_id JOIN admin.pessoa p ON p.id=v.pessoa_id
            WHERE s.organizacao_id=? AND s.unidade_id=? AND s.data BETWEEN ? AND ?
            ORDER BY s.data DESC,s.criado_em DESC
            """).params(c.organizacaoId(),unidade,inicio==null?LocalDate.of(1900,1,1):inicio,
                fim==null?LocalDate.of(9999,12,31):fim).query((rs,n)->{
                    try {
                        return new Sedimento(rs.getObject("id",UUID.class),rs.getObject("data",LocalDate.class),
                            rs.getString("codigo"),rs.getString("primeiro"),rs.getString("segundo"),rs.getBigDecimal("limite"),
                            json.readValue(rs.getString("itens"),Item[].class),rs.getString("acao"),rs.getString("nota"),
                            rs.getString("autor"),rs.getObject("criado_em",OffsetDateTime.class));
                    } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
                }).list();
    }

    record Periodo(String area,int ano,Integer mes) {}
    record Emissao(UUID id,String area,LocalDate inicio,LocalDate fim,String autor,OffsetDateTime criadoEm) {}

    @PostMapping("/relatorios")
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public Emissao emitir(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,@RequestParam UUID unidade,
                          @RequestBody Periodo p) {
        var documento=gerar(conta,vinculo,unidade,p,false);
        var e=documento.emissao();
        db.sql("""
            INSERT INTO labs.cq_relatorio(id,organizacao_id,unidade_id,vinculo_id,autor,criado_em,area,inicio,fim,arquivo)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            """).params(e.id(),documento.empresa(),unidade,vinculo,e.autor(),e.criadoEm(),p.area(),e.inicio(),e.fim(),documento.arquivo()).update();
        return e;
    }

    @PostMapping("/previa")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<byte[]> previa(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                                         @RequestParam UUID unidade,@RequestBody Periodo periodo) {
        var documento=gerar(conta,vinculo,unidade,periodo,true);
        return ResponseEntity.ok().header("Content-Type","application/pdf").header("Cache-Control","no-store")
            .body(documento.arquivo());
    }

    private record Documento(Emissao emissao,UUID empresa,byte[] arquivo) {}
    private Documento gerar(Conta conta,UUID vinculo,UUID unidade,Periodo p,boolean previa) {
        var c=rotinas.qualidade(conta,vinculo,unidade,"registrar_cq");
        exigir(p.area()!=null && AREAS.contains(p.area()) && p.ano()>=1900 && p.ano()<=9999
            && (p.mes()==null || p.mes()>=1 && p.mes()<=12),"Confira área, ano e mês.");
        var inicio=LocalDate.of(p.ano(),p.mes()==null?1:p.mes(),1);
        var fim=(p.mes()==null?inicio.plusYears(1):inicio.plusMonths(1)).minusDays(1);
        var e=new Emissao(UUID.randomUUID(),p.area(),inicio,fim,conta.getUsername(),OffsetDateTime.now());
        var refs=qualidade.referencias(conta,vinculo,unidade);
        var registros=qualidade.historico(conta,vinculo,unidade,p.area(),inicio,fim);
        List<Comparativo> pares="hematologia".equals(p.area())?qualidade.comparativos(conta,vinculo,unidade,inicio,fim):List.of();
        List<Sedimento> sed="uroanalise".equals(p.area())?sedimentos(conta,vinculo,unidade,inicio,fim):List.of();
        exigir(!registros.isEmpty() || !pares.isEmpty() || !sed.isEmpty(),"Não há registros nesta área e período.");
        var nome=db.sql("SELECT nome FROM admin.unidade WHERE organizacao_id=? AND id=?")
            .params(c.organizacaoId(),unidade).query(String.class).single();
        var bytes=RelatorioCQ.gerar(e,c.empresa(),c.cor(),nome,refs,registros,pares,sed,previa);
        return new Documento(e,c.organizacaoId(),bytes);
    }

    @GetMapping("/relatorios")
    public List<Emissao> emissoes(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                                 @RequestParam UUID unidade,@RequestParam String area) {
        var c=rotinas.qualidade(conta,vinculo,unidade);
        return db.sql("""
            SELECT id,area,inicio,fim,autor,criado_em FROM labs.cq_relatorio
            WHERE organizacao_id=? AND unidade_id=? AND area=? ORDER BY criado_em DESC
            """).params(c.organizacaoId(),unidade,area).query(Emissao.class).list();
    }

    @GetMapping("/arquivo")
    public ResponseEntity<byte[]> baixar(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                                         @RequestParam UUID unidade,@RequestParam UUID id) {
        var c=rotinas.qualidade(conta,vinculo,unidade);
        var pdf=db.sql("SELECT arquivo FROM labs.cq_relatorio WHERE organizacao_id=? AND unidade_id=? AND id=?")
            .params(c.organizacaoId(),unidade,id).query((rs,n)->rs.getBytes(1)).optional()
            .orElseThrow(()->new Falha(NOT_FOUND,"Relatório indisponível."));
        return ResponseEntity.ok().header("Content-Type","application/pdf").header("Cache-Control","no-store")
            .header("Content-Disposition","attachment; filename=cq-"+id+".pdf").body(pdf);
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> falha(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));
    }
}
