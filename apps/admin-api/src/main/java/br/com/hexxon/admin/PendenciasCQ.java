package br.com.hexxon.admin;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import static org.springframework.http.HttpStatus.*;
import static br.com.hexxon.admin.Qualidade.*;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/cq/pendencias")
class PendenciasCQ {
    private final RotinasLabs rotinas;
    private final Qualidade qualidade;
    private final JdbcClient db;
    PendenciasCQ(RotinasLabs rotinas,Qualidade qualidade,JdbcClient db) {
        this.rotinas=rotinas;
        this.qualidade=qualidade;
        this.db=db;
    }

    record Item(UUID origemId,String exame,String area,String lote,String nivel,String equipamento,
                LocalDate data,BigDecimal valor,BigDecimal alvo,BigDecimal dp,BigDecimal limite,String motivo,
                String situacaoOriginal,OffsetDateTime corte,String acao,String justificativa,
                OffsetDateTime instante,String autor,UUID leituraId,UUID referencia) {}
    record Revisao(Item item,List<Referencia> opcoes) {}
    record Fila(List<RotinasLabs.Unidade> unidades,UUID unidade,List<Revisao> registros) {}
    record Decisao(UUID origem,String acao,UUID referencia,String justificativa,boolean confirmar) {}

    private static final String CONSULTA="""
        SELECT f.origem_id,f.exame,f.area,f.lote,f.nivel,f.equipamento,f.data,f.valor,f.alvo,f.dp,f.limite,
               f.motivo,f.situacao_original,f.corte,d.acao,d.justificativa,d.instante,p.identidade autor,
               d.leitura_id,l.referencia
        FROM labs.cq_fila f LEFT JOIN labs.cq_decisao d USING (organizacao_id,unidade_id,origem_id)
        LEFT JOIN admin.vinculo v ON v.id=d.vinculo_id LEFT JOIN admin.pessoa p ON p.id=v.pessoa_id
        LEFT JOIN labs.cq_leitura l ON l.id=d.leitura_id AND l.revisao=1
        WHERE f.organizacao_id=? AND f.unidade_id=?
        """;

    private static String chave(String s) {
        return s==null?"":s.strip().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT);
    }

    private static boolean corresponde(String origem,String destino) {
        return chave(origem).isEmpty() || chave(origem).equals(chave(destino));
    }

    private static boolean compativel(Item i,Referencia r) {
        String area=switch(chave(i.area())) {
            case "bioquimica","bioquímica" -> "bioquimica";
            case "coagulacao","coagulação" -> "coagulacao";
            default -> "";
        };
        return r.area().equals(area) && r.ativo() && !r.conflito() && r.conjunto()==null && !"texto".equals(r.modo())
            && dataValida(i.data()) && !i.data().isAfter(LocalDate.now()) && numero(i.valor())
            && !i.data().isBefore(r.inicio()) && (r.fim()==null || !i.data().isAfter(r.fim()))
            && !chave(i.exame()).isEmpty() && corresponde(i.exame(),r.nome())
            && corresponde(i.nivel(),r.nivel()) && corresponde(i.lote(),r.lote())
            && corresponde(i.equipamento(),r.equipamento())
            && (i.alvo()==null || r.alvo()!=null && i.alvo().compareTo(r.alvo())==0)
            && (i.dp()==null || r.dp()!=null && i.dp().compareTo(r.dp())==0)
            && (r.exameId()!=null ? i.limite()!=null : i.limite()==null || r.limite()!=null && i.limite().compareTo(r.limite())==0);
    }

    private PortalCliente.Contexto autorizado(PortalCliente.Conta conta,UUID vinculo) {
        var c=rotinas.acesso(conta,vinculo,"qualidade");
        if (!"administrador".equals(c.papel())) throw new Falha(FORBIDDEN,"Revisão restrita à administração do laboratório.");
        return c;
    }

    @GetMapping
    @Transactional(readOnly=true)
    public Fila listar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                       @RequestParam(required=false) UUID unidade) {
        var c=autorizado(conta,vinculo);
        var unidades=rotinas.unidades(c);
        if (unidade==null && !unidades.isEmpty()) unidade=unidades.getFirst().id();
        rotinas.validarUnidade(unidades,unidade);
        var refs=qualidade.referencias(conta,vinculo,unidade);
        var itens=db.sql(CONSULTA+" ORDER BY d.instante DESC NULLS FIRST,f.data DESC,f.origem_id")
            .params(c.organizacaoId(),unidade).query(Item.class).list();
        return new Fila(unidades,unidade,itens.stream().map(i->new Revisao(i,refs.stream()
            .filter(r->i.acao()==null?compativel(i,r):r.id().equals(i.referencia())).toList())).toList());
    }

    @PostMapping(consumes="application/json")
    @Transactional
    public Map<String,String> decidir(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                      @RequestParam UUID unidade,@RequestBody Decisao d) {
        var c=autorizado(conta,vinculo);
        rotinas.qualidade(conta,vinculo,unidade,"importar_cq");
        rotinas.qualidade(conta,vinculo,unidade,"registrar_cq");
        boolean incorporar="incorporar".equals(d.acao());
        exigir(d.confirmar() && d.origem()!=null && (incorporar || "arquivar".equals(d.acao()))
            && incorporar==(d.referencia()!=null),"Confira a decisão e confirme a revisão.");
        String motivo=texto(d.justificativa(),240,true);
        var i=db.sql(CONSULTA+" AND f.origem_id=?").params(c.organizacaoId(),unidade,d.origem())
            .query(Item.class).optional().orElseThrow(()->new Falha(NOT_FOUND,"Pendência não encontrada nesta unidade."));
        if (i.acao()!=null) throw new Falha(CONFLICT,"Pendência já revisada. Atualize a lista.");
        UUID leitura=null;
        if (incorporar) {
            var ref=qualidade.referencias(conta,vinculo,unidade).stream()
                .filter(r->r.id().equals(d.referencia()) && compativel(i,r)).findFirst()
                .orElseThrow(()->new Falha(BAD_REQUEST,"A referência não é compatível com a medição original."));
            var linha=new Entrada(i.data(),"LABBIO-REV-"+i.origemId(),i.valor(),null,
                "Revisão do LabBio · "+i.origemId()+" · Avaliação Hexxon na incorporação",ref.exameId()!=null?i.limite():null,motivo,null);
            leitura=qualidade.incorporar(c.organizacaoId(),unidade,vinculo,ref,linha);
        }
        // A chave única escolhe uma única decisão. Uma disputa reverte também a leitura.
        db.sql("""
            INSERT INTO labs.cq_decisao(organizacao_id,unidade_id,origem_id,vinculo_id,justificativa,acao,leitura_id)
            VALUES (?,?,?,?,?,?,?)
            """).params(c.organizacaoId(),unidade,d.origem(),vinculo,motivo,d.acao(),leitura).update();
        return Map.of("acao",d.acao());
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<Map<String,String>> repetido() {
        return ResponseEntity.status(CONFLICT).body(Map.of("erro","Decisão ou rodada já registrada. Atualize a lista."));
    }
    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> falha(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));
    }
}
