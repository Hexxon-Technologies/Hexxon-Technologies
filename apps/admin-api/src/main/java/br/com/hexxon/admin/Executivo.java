package br.com.hexxon.admin;

import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/executivo")
class Executivo {
    private final JdbcClient db;

    Executivo(JdbcClient db) {
        this.db = db;
    }

    record Preferencias(int pagina, Boolean compacto, long revisao) {}
    record Produto(String codigo, boolean disponivel) {}
    record Evento(long id, UUID empresa, String nome, String acao, OffsetDateTime instante, boolean lido) {}
    record Detalhe(UUID id, String interno, String publico, boolean verificado, String origem,
                   int unidades, int acessos, long criacao, List<String> modulos) {}
    record Carteira(List<ConsultaLocal.Empresa> empresas, List<Detalhe> detalhes,
                    List<Produto> produtos, List<Evento> eventos, Preferencias preferencias) {}

    private Preferencias preferencias() {
        return db.sql("SELECT pagina, compacto, revisao FROM admin.preferencia_painel WHERE id=1")
            .query(Preferencias.class).single();
    }

    @GetMapping
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    Carteira obter(@AuthenticationPrincipal Seguranca.Conta conta) {
        var empresas = db.sql("SELECT * FROM admin.resumo_empresa ORDER BY nome,id")
            .query(ConsultaLocal.Empresa.class).list();
        var produtos = db.sql("SELECT codigo, disponivel FROM admin.produto ORDER BY disponivel DESC,codigo")
            .query(Produto.class).list();
        var eventos = db.sql("""
            SELECT e.id, o.id empresa, o.nome, e.acao, e.instante, l.evento_id IS NOT NULL lido
            FROM admin.evento e JOIN admin.organizacao o ON o.id=e.organizacao_id
            LEFT JOIN admin.leitura_evento l ON l.evento_id=e.id AND l.operador_id=?
            ORDER BY e.instante DESC,e.id DESC LIMIT 50
            """).param(conta.id).query(Evento.class).list();
        Map<UUID,Map<String,Boolean>> escolhas = new HashMap<>();
        db.sql("""
            SELECT m.organizacao_id, m.modulo, m.habilitado FROM admin.modulo_organizacao m
            JOIN admin.assinatura a ON a.id=m.assinatura_id AND a.situacao<>'encerrada'
            WHERE m.produto='labs'
            """).query((rs,n)->{
                escolhas.computeIfAbsent(rs.getObject(1,UUID.class), k->new HashMap<>())
                    .put(rs.getString(2),rs.getBoolean(3));
                return 0;
            }).list();
        var detalhes = db.sql("""
            SELECT o.id,
              (SELECT min(nome) FROM admin.dominio WHERE organizacao_id=o.id AND finalidade='interno') interno,
              d.nome publico, d.verificado_em IS NOT NULL verificado, i.origem,
              (SELECT count(*) FROM admin.unidade WHERE organizacao_id=o.id AND ativa) unidades,
              (SELECT count(*) FROM admin.vinculo WHERE organizacao_id=o.id AND ativo AND portal_aceito_em IS NOT NULL) acessos,
              (SELECT coalesce(sum(criacao_centavos),0) FROM admin.projeto_avulso WHERE organizacao_id=o.id) criacao
            FROM admin.organizacao o
            LEFT JOIN admin.dominio d ON d.organizacao_id=o.id AND d.finalidade='publico'
            LEFT JOIN admin.assinatura a ON a.organizacao_id=o.id AND a.situacao<>'encerrada'
            LEFT JOIN admin.implantacao i ON i.assinatura_id=a.id AND i.produto='labs'
            """).query((rs,n)->{
                UUID id=rs.getObject("id",UUID.class);
                var flags=escolhas.getOrDefault(id,Map.of());
                String origem=rs.getString("origem");
                List<String> modulos=origem==null ? List.of() : GestaoEmpresaService.MODULOS_LABS.stream()
                    .filter(m->flags.getOrDefault(m,GestaoEmpresaService.MODULOS_PADRAO.contains(m))).toList();
                return new Detalhe(id,rs.getString("interno"),rs.getString("publico"),rs.getBoolean("verificado"),
                    origem,rs.getInt("unidades"),rs.getInt("acessos"),rs.getLong("criacao"),modulos);
            }).list();
        return new Carteira(empresas,detalhes,produtos,eventos,preferencias());
    }

    @PostMapping("/leituras")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void ler(@AuthenticationPrincipal Seguranca.Conta conta, @RequestBody List<Long> ids) {
        if (ids.isEmpty() || ids.size()>50 || ids.stream().anyMatch(id->id==null || id<=0))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        db.sql("""
            INSERT INTO admin.leitura_evento(operador_id,evento_id)
            SELECT :operador,id FROM admin.evento WHERE id IN (:ids)
            ON CONFLICT DO NOTHING
            """).param("operador",conta.id).param("ids",ids).update();
    }

    @PutMapping("/preferencias")
    @Transactional
    Preferencias salvar(@AuthenticationPrincipal Seguranca.Conta conta, @RequestBody Preferencias dados) {
        if (!List.of(5,10,25,50).contains(dados.pagina()) || dados.compacto()==null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        int changed=db.sql("""
            UPDATE admin.preferencia_painel SET pagina=?, compacto=?, revisao=revisao+1,
                atualizado_por=?, atualizado_em=now() WHERE id=1 AND revisao=?
            """).params(dados.pagina(),dados.compacto(),conta.id,dados.revisao()).update();
        if(changed!=1) throw new ResponseStatusException(HttpStatus.CONFLICT);
        return preferencias();
    }
}
