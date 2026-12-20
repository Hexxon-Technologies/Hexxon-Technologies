package br.com.hexxon.admin;

import java.time.*;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import static org.springframework.http.HttpStatus.*;
import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import br.com.hexxon.admin.PortalCliente.Conta;
import static br.com.hexxon.admin.Qualidade.*;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/cq")
class GestaoRelatoriosCQ {
    private final JdbcClient db;
    private final RotinasLabs rotinas;
    private final PortalCliente portal;
    private final PasswordEncoder encoder;
    private final Map<UUID,Deque<Instant>> tentativas=new HashMap<>();
    private static final Set<String> ETIQUETAS=Set.of("Rascunho","Revisão interna","Mensal","Sem etiqueta");
    private static final String DECLARACAO="Conferi este PDF e confirmo minha assinatura eletrônica interna de ensaio.";

    GestaoRelatoriosCQ(JdbcClient db,RotinasLabs rotinas,PortalCliente portal,PasswordEncoder encoder) {
        this.db=db;
        this.rotinas=rotinas;
        this.portal=portal;
        this.encoder=encoder;
    }

    record Pedido(UUID id,int revisao,String resumo,String acao,String detalhe,boolean confirmar,String senha) {
        @Override public String toString() { return "Pedido de gestão de relatório"; }
    }
    record Evento(UUID relatorio,UUID vinculo,int revisao,String acao,String detalhe,String nome,String autor,
                  String papel,String resumo,OffsetDateTime criadoEm) {}
    record Documento(UUID id,String area,LocalDate inicio,LocalDate fim,String autor,OffsetDateTime criadoEm,
                     String resumo,String unidade) {}
    record Ficha(Documento documento,List<Evento> eventos,String estado,String etiqueta,boolean integro) {}
    record Painel(List<Ficha> fichas,boolean podeAssinar,boolean podeCancelar,String declaracao) {}

    private static final String DOCUMENTOS="""
        SELECT r.id,r.area,r.inicio,r.fim,r.autor,r.criado_em,r.resumo,u.nome unidade
        FROM labs.cq_relatorio r JOIN admin.unidade u ON r.unidade_id=u.id
        WHERE r.organizacao_id=? AND r.unidade_id=?
        """;
    private static final String EVENTOS="""
        SELECT e.relatorio,e.vinculo_id vinculo,e.revisao,e.acao,e.detalhe,e.nome,e.autor,e.papel,e.resumo,e.criado_em
        FROM labs.cq_evento e JOIN labs.cq_relatorio r ON r.id=e.relatorio
        WHERE r.organizacao_id=? AND r.unidade_id=?
        """;

    private static Ficha ficha(Documento doc,List<Evento> eventos) {
        String estado="Pendente",etiqueta="Sem etiqueta";
        boolean integro=true;
        for (var e:eventos) {
            integro &= doc.resumo().equals(e.resumo());
            switch (e.acao()) {
                case "assinar" -> estado="Assinado";
                case "cancelar" -> estado="Cancelado";
                case "classificar" -> etiqueta=e.detalhe();
            }
        }
        return new Ficha(doc,eventos,estado,etiqueta,integro);
    }
    private Ficha obter(UUID org,UUID unidade,UUID id) {
        var doc=db.sql(DOCUMENTOS+" AND r.id=?").params(org,unidade,id).query(Documento.class).optional()
            .orElseThrow(()->new Falha(NOT_FOUND,"Relatório indisponível."));
        return ficha(doc,db.sql(EVENTOS+" AND r.id=? ORDER BY e.revisao").params(org,unidade,id).query(Evento.class).list());
    }
    private boolean conferir(Conta conta,UUID vinculo) {
        return portal.area(conta,vinculo).permissoes().contains("conferir_liberar_resultados");
    }

    @GetMapping("/gestao")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Painel listar(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                         @RequestParam UUID unidade,@RequestParam String area) {
        var c=rotinas.qualidade(conta,vinculo,unidade);
        exigir(AREAS.contains(area),"Confira a área.");
        var eventos=new HashMap<UUID,List<Evento>>();
        db.sql(EVENTOS+" AND r.area=? ORDER BY e.revisao").params(c.organizacaoId(),unidade,area)
            .query(Evento.class).list().forEach(e->eventos.computeIfAbsent(e.relatorio(),k->new ArrayList<>()).add(e));
        var fichas=db.sql(DOCUMENTOS+" AND r.area=? ORDER BY r.criado_em DESC")
            .params(c.organizacaoId(),unidade,area).query(Documento.class).list().stream()
            .map(d->ficha(d,eventos.getOrDefault(d.id(),List.of()))).toList();
        boolean registrar=portal.area(conta,vinculo).permissoes().contains("registrar_cq");
        return new Painel(fichas,registrar && conferir(conta,vinculo),registrar && "administrador".equals(c.papel()),DECLARACAO);
    }

    private synchronized void limitar(UUID pessoa) {
        var agora=Instant.now();
        tentativas.values().removeIf(fila->{
            while (!fila.isEmpty() && fila.peekFirst().isBefore(agora.minusSeconds(60))) fila.removeFirst();
            return fila.isEmpty();
        });
        var fila=tentativas.computeIfAbsent(pessoa,k->new ArrayDeque<>());
        if (fila.size()>=5) throw new Falha(TOO_MANY_REQUESTS,"Aguarde um minuto antes de confirmar novamente.");
        fila.addLast(agora);
    }

    @PostMapping("/gestao")
    @Transactional
    public Map<String,Integer> registrar(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                                         @RequestParam UUID unidade,@RequestBody Pedido p) {
        var c=rotinas.qualidade(conta,vinculo,unidade,"registrar_cq");
        exigir(p.id()!=null && p.acao()!=null && Set.of("classificar","assinar","cancelar").contains(p.acao()),"Ação inválida.");
        boolean cancelar="cancelar".equals(p.acao());
        if (cancelar?!"administrador".equals(c.papel()):!conferir(conta,vinculo))
            throw new Falha(FORBIDDEN,"Sem permissão para esta ação.");
        var f=obter(c.organizacaoId(),unidade,p.id());
        if (!f.integro() || !f.documento().resumo().equals(p.resumo()) || f.eventos().size()!=p.revisao()
            || "Cancelado".equals(f.estado()) || ("assinar".equals(p.acao()) && !"Pendente".equals(f.estado())))
            throw new Falha(CONFLICT,"O documento mudou ou a ação não está disponível. Atualize o histórico.");
        String detalhe;
        if ("classificar".equals(p.acao())) {
            detalhe=texto(p.detalhe(),40,true);
            exigir(ETIQUETAS.contains(detalhe) && !detalhe.equals(f.etiqueta()),"Escolha outra etiqueta.");
        } else {
            detalhe=cancelar?texto(p.detalhe(),500,true):DECLARACAO;
            exigir(p.confirmar() && p.senha()!=null && !p.senha().isBlank() && p.senha().length()<=256,
                "Confirme a declaração e informe sua senha.");
            limitar(conta.pessoa);
            var hash=db.sql("SELECT senha_hash FROM admin.conta_cliente WHERE pessoa_id=?")
                .param(conta.pessoa).query(String.class).single();
            exigir(encoder.matches(p.senha(),hash),"Não foi possível confirmar sua senha.");
            synchronized(this) { tentativas.remove(conta.pessoa); }
        }
        var nome=db.sql("SELECT coalesce(nullif(trim(nome),''),identidade) FROM admin.pessoa WHERE id=?")
            .param(conta.pessoa).query(String.class).single();
        int revisao=p.revisao()+1;
        int gravados=db.sql("""
            INSERT INTO labs.cq_evento(relatorio,revisao,acao,detalhe,vinculo_id,nome,autor,papel,resumo)
            VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
            """).params(p.id(),revisao,p.acao(),detalhe,vinculo,nome,conta.getUsername(),c.papel(),p.resumo()).update();
        if (gravados!=1) throw new Falha(CONFLICT,"Outro profissional atualizou a emissão. Recarregue o histórico.");
        return Map.of("revisao",revisao);
    }

    @GetMapping("/comprovante")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<byte[]> comprovante(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                                               @RequestParam UUID unidade,@RequestParam UUID id) {
        var c=rotinas.qualidade(conta,vinculo,unidade);
        var f=obter(c.organizacaoId(),unidade,id);
        exigir(f.integro() && !f.eventos().isEmpty(),"Não há comprovante disponível.");
        return ResponseEntity.ok().header("Content-Type","application/pdf").header("Cache-Control","no-store")
            .header("Content-Disposition","attachment; filename=historico-"+id+".pdf")
            .body(RelatorioCQ.comprovante(c.empresa(),c.cor(),f));
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> falha(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));
    }
}
