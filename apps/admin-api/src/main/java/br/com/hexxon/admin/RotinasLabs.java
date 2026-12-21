package br.com.hexxon.admin;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.http.HttpStatus.*;
import br.com.hexxon.admin.GestaoEmpresaService.Falha;

@Service
class RotinasLabs {
    record Unidade(UUID id,String nome) {}
    record Item(UUID id,String nome,String codigo,LocalDate prazo,int saldo,boolean encerrado,long revisao,
                int emUso,String fabricante,String categoria,String temperatura,String localizacao,
                String fornecedor,LocalDate recebimento,LocalDate abertura) {}
    record Movimento(Long revisao,String acao,Integer quantidade,LocalDate prazo,String nota,String autor,OffsetDateTime instante,
                     LocalDate data,Integer saldo,Integer emUso,Long estornoDe,boolean estornavel,
                     String nome,String codigo,String fabricante,LocalDate abertura,String motivo,Integer antesFechadas,Integer antesAbertas) {}
    record Pendencia(UUID origemId,String nome,String codigo,String fabricante,String motivos,
                     String categoria,String temperatura,String localizacao,String fornecedor,
                     LocalDate recebimento,LocalDate abertura,LocalDate prazo,Integer saldo,Integer emUso,
                     boolean arquivado,String situacao,OffsetDateTime corte) {}
    record Conferencia(UUID origem,boolean confirmar,Pedido lote) {}
    record Lista(List<Unidade> unidades, UUID unidade, LocalDate hoje, List<Item> itens, List<String> acoesCQ,List<Pendencia> pendenciasEstoque,boolean podeConciliar,boolean consultaCQ) {}
    record Pedido(UUID envio,UUID unidade,UUID id,Long revisao,String acao,String nome,String codigo,
                  LocalDate prazo,Integer quantidade,String nota,Integer emUso,String fabricante,String categoria,
                  String temperatura,String localizacao,String fornecedor,LocalDate recebimento,LocalDate abertura,
                  LocalDate data,Long estornoDe,String motivo) {}
    private static final Map<String,String> MODULOS=Map.of("qualidade","controle_qualidade",
        "reagentes","estoque_reagentes","equipamentos","manutencao_temperaturas",
        "temperatura","manutencao_temperaturas");
    private final PortalCliente portal;
    private final JdbcClient db;
    private final EstoqueReagentes estoque;
    static final String ITENS="""
        SELECT id,nome,codigo,prazo,saldo,encerrado,revisao,em_uso,fabricante,categoria,
               temperatura,localizacao,fornecedor,recebimento,abertura FROM labs.registro
        WHERE organizacao_id=? AND unidade_id=? AND rotina=?
        """;

    RotinasLabs(PortalCliente portal,JdbcClient db,EstoqueReagentes estoque) {
        this.estoque=estoque;
        this.portal=portal;
        this.db=db;
    }

    PortalCliente.Contexto acesso(PortalCliente.Conta conta,UUID vinculo,String rotina) {
        return areaPermitida(conta,vinculo,rotina).contexto();
    }

    private PortalCliente.Area areaPermitida(PortalCliente.Conta conta,UUID vinculo,String rotina) {
        var area=portal.area(conta,vinculo);
        if (!MODULOS.containsKey(rotina) || !area.modulosLabs().contains(MODULOS.get(rotina)))
            throw new Falha(FORBIDDEN,"Rotina indisponível para este vínculo.");
        return area;
    }

    PortalCliente.Contexto qualidade(PortalCliente.Conta conta,UUID vinculo,UUID unidade) {
        return qualidade(conta,vinculo,unidade,"consultar_cq");
    }

    PortalCliente.Contexto qualidade(PortalCliente.Conta conta,UUID vinculo,UUID unidade,String acao) {
        var area=areaPermitida(conta,vinculo,"qualidade");
        if (!area.permissoes().contains(acao))
            throw new Falha(FORBIDDEN,"Seu papel não permite esta ação no controle de qualidade.");
        var contexto=area.contexto();
        validarUnidade(unidades(contexto),unidade);
        return contexto;
    }

    List<Unidade> unidades(PortalCliente.Contexto c) {
        return db.sql("""
            SELECT id,nome FROM admin.unidade WHERE organizacao_id=? AND ativa
            AND (?::uuid IS NULL OR id=?) ORDER BY principal DESC,nome
            """).params(c.organizacaoId(),c.unidadeId(),c.unidadeId()).query(Unidade.class).list();
    }

    record Indicador(String rotina,long abertos,long atrasados) {}
    record PainelUnidade(String unidade,List<Indicador> indicadores,long pendenciasEstoque,
                         long lotesVencendo,long manutencoesHoje,long manutencoesSemana,long cqMes,
                         long tempNaoConformesMes,long calibracoesVencendo,long pendenciasCQ,
                         long marcacoesPendentes,long conversasHumano) {}

    PainelUnidade resumo(PortalProdutos.Entrada entrada,PortalProdutos.Resumo temperatura) {
        var permitidas=unidades(entrada.contexto());
        if (permitidas.isEmpty()) return new PainelUnidade("",List.of(),0,0,0,0,0,0,0,0,0,0);
        var unidade=permitidas.get(0);
        LocalDate hoje=LocalDate.now();
        UUID org=entrada.contexto().organizacaoId();
        var indicadores=db.sql("""
            SELECT rotina,count(*) AS abertos,count(*) FILTER (WHERE prazo<?) AS atrasados
            FROM labs.registro WHERE unidade_id=? AND organizacao_id=? AND NOT encerrado GROUP BY rotina
            """).params(hoje,unidade.id(),org)
            .query(Indicador.class).list().stream()
            .filter(i->entrada.modulos().contains(MODULOS.get(i.rotina()))).toList();
        boolean temEstoque=entrada.modulos().contains("estoque_reagentes");
        long pendentes=temEstoque ? db.sql("""
            SELECT count(*) FROM labs.pendencias_estoque WHERE organizacao_id=? AND unidade_id=?
            """).params(org,unidade.id()).query(Long.class).single() : 0;
        long vencendo=temEstoque ? db.sql("""
            SELECT count(*) FROM labs.registro
            WHERE organizacao_id=? AND unidade_id=? AND rotina='reagentes' AND NOT encerrado
              AND prazo BETWEEN ? AND ?
            """).params(org,unidade.id(),hoje,hoje.plusDays(30)).query(Long.class).single() : 0;
        boolean temMan=entrada.modulos().contains("manutencao_temperaturas");
        long manHoje=temMan ? db.sql("""
            SELECT count(*) FROM labs.registro
            WHERE organizacao_id=? AND unidade_id=? AND rotina='equipamentos' AND NOT encerrado AND prazo=?
            """).params(org,unidade.id(),hoje).query(Long.class).single() : 0;
        long manSemana=temMan ? db.sql("""
            SELECT count(*) FROM labs.registro
            WHERE organizacao_id=? AND unidade_id=? AND rotina='equipamentos' AND NOT encerrado
              AND prazo>? AND prazo<=?
            """).params(org,unidade.id(),hoje,hoje.plusDays(7)).query(Long.class).single() : 0;
        long cqMes=entrada.modulos().contains("controle_qualidade") ? db.sql("""
            SELECT count(*) FROM (
                SELECT DISTINCT ON (l.id) l.anulada,l.data
                FROM labs.cq_leitura l JOIN labs.cq_referencia r ON r.id=l.referencia
                WHERE r.organizacao_id=? AND r.unidade_id=?
                ORDER BY l.id,l.revisao DESC
            ) u WHERE NOT u.anulada AND u.data BETWEEN ? AND ?
            """).params(org,unidade.id(),hoje.withDayOfMonth(1),hoje.withDayOfMonth(hoje.lengthOfMonth())).query(Long.class).single() : 0;
        long pendenciasCQ=entrada.revisarCQ() ? db.sql("""
            SELECT count(*) FROM labs.cq_fila f LEFT JOIN labs.cq_decisao d USING (organizacao_id,unidade_id,origem_id)
            WHERE f.organizacao_id=? AND f.unidade_id=? AND d.origem_id IS NULL
            """).params(org,unidade.id()).query(Long.class).single() : 0;
        boolean temRecepcao=entrada.modulos().contains("recepcao_resultados");
        long marcacoesPendentes=temRecepcao ? db.sql("""
            SELECT count(*) FROM labs.recepcao_marcacao
            WHERE organizacao_id=? AND unidade_id=? AND status IN ('PENDENTE','AGUARDANDO_COMPLEMENTO','EM_DIGITACAO')
            """).params(org,unidade.id()).query(Long.class).single() : 0;
        long conversasHumano=temRecepcao ? db.sql("""
            SELECT count(*) FROM labs.recepcao_conversa
            WHERE organizacao_id=? AND unidade_id=? AND modo='AGUARDANDO_HUMANO'
            """).params(org,unidade.id()).query(Long.class).single() : 0;
        return new PainelUnidade(unidade.nome(),indicadores,pendentes,vencendo,manHoje,manSemana,cqMes,
            temperatura==null ? 0 : temperatura.naoConformesMes(),
            temperatura==null ? 0 : temperatura.calibracoesVencendo(),pendenciasCQ,
            marcacoesPendentes,conversasHumano);
    }

    void validarUnidade(List<Unidade> permitidas, UUID id) {
        if (id==null || permitidas.stream().noneMatch(u->u.id().equals(id)))
            throw new Falha(FORBIDDEN,"Unidade indisponível.");
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Lista listar(PortalCliente.Conta conta,UUID vinculo,String rotina,UUID unidade) {
        var area=areaPermitida(conta,vinculo,rotina);
        var c=area.contexto();
        var permitidas=unidades(c);
        if (unidade==null && !permitidas.isEmpty()) unidade=permitidas.get(0).id();
        validarUnidade(permitidas,unidade);
        var itens=db.sql(ITENS+" ORDER BY encerrado,prazo,nome,id").params(c.organizacaoId(),unidade,rotina).query(Item.class).list();
        var acoes=area.permissoes().stream().filter(p->p.endsWith("_cq")).toList();
        List<Pendencia> pendencias=rotina.equals("reagentes") ? db.sql("""
            SELECT * FROM labs.pendencias_estoque
            WHERE organizacao_id=? AND unidade_id=? ORDER BY arquivado,nome,codigo,origem_id
            """).params(c.organizacaoId(),unidade).query(Pendencia.class).list() : List.of();
        return new Lista(permitidas,unidade,LocalDate.now(),itens,acoes,pendencias,
            area.permissoes().contains("conciliar_estoque"),area.modulosLabs().contains("controle_qualidade")
            && area.permissoes().contains("consultar_cq"));
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<Movimento> historico(PortalCliente.Conta conta,UUID vinculo,String rotina,UUID unidade,UUID id) {
        var c=acesso(conta,vinculo,rotina);
        validarUnidade(unidades(c),unidade);
        Long alvo=rotina.equals("reagentes") ? estoque.ultimaReversivel(c.organizacaoId(),unidade,id) : null;
        return db.sql("""
            SELECT m.revisao,CASE WHEN ce.envio IS NOT NULL THEN 'conciliar' ELSE m.acao END acao,m.quantidade,m.prazo,m.nota,p.identidade AS autor,m.instante,
                   m.data,m.saldo,m.em_uso,m.estorno_de,
                   NOT r.encerrado AND m.revisao=coalesce(?::bigint,0) AS estornavel,
                   m.cadastro->>'nome' AS nome,m.cadastro->>'codigo' AS codigo,
                   m.cadastro->>'fabricante' AS fabricante,m.abertura,m.motivo,
                   NULL::int antes_fechadas,NULL::int antes_abertas
            FROM labs.movimento m JOIN labs.registro r ON r.id=m.registro_id
            LEFT JOIN labs.conciliacao_estoque ce ON ce.envio=m.envio
            JOIN admin.vinculo v ON v.id=m.vinculo_id JOIN admin.pessoa p ON p.id=v.pessoa_id
            WHERE r.organizacao_id=? AND r.unidade_id=? AND r.rotina=? AND r.id=?
            UNION ALL
            SELECT NULL::bigint,acao,quantidade,NULL::date,nota,autor,instante,data,NULL::int,NULL::int,
                   NULL::bigint,false,NULL::text,NULL::text,NULL::text,NULL::date,motivo,antes_fechadas,antes_abertas
            FROM labs.historico_estoque
            WHERE organizacao_id=? AND unidade_id=? AND registro_id=? AND ?='reagentes'
            ORDER BY revisao DESC NULLS LAST,instante DESC
            """).params(alvo,c.organizacaoId(),unidade,rotina,id,c.organizacaoId(),unidade,id,rotina).query(Movimento.class).list();
    }

    @Transactional
    public UUID conciliar(PortalCliente.Conta conta,UUID vinculo,Conferencia pedido) {
        var area=areaPermitida(conta,vinculo,"reagentes");
        if (!area.permissoes().contains("conciliar_estoque"))
            throw new Falha(FORBIDDEN,"Seu perfil não pode conciliar estoque.");
        var c=area.contexto();
        var d=pedido.lote();
        if (d==null || pedido.origem()==null || !pedido.confirmar() || !"criar".equals(d.acao())
                || d.data()!=null || d.motivo()!=null)
            throw new Falha(BAD_REQUEST,"Confirme a conferência do lote e dos dois saldos.");
        validarUnidade(unidades(c),d.unidade());
        String motivo=texto(d.nota(),240);
        var origem=db.sql("""
            SELECT * FROM labs.pendencias_estoque WHERE organizacao_id=? AND unidade_id=? AND origem_id=?
            """).params(c.organizacaoId(),d.unidade(),pedido.origem()).query(Pendencia.class).optional()
            .orElseThrow(()->new Falha(CONFLICT,"Pendência indisponível. Atualize a lista da unidade."));
        if (d.emUso()!=null && d.emUso()>0 && d.abertura()==null)
            throw new Falha(BAD_REQUEST,"Confira a data de abertura das unidades em uso.");
        if ((origem.recebimento()!=null && d.recebimento()==null) ||
            (origem.abertura()!=null && d.abertura()==null))
            throw new Falha(BAD_REQUEST,"Corrija as datas originais sem apagar as informações.");
        UUID id=registrar(conta,vinculo,"reagentes",d);
        try {
            db.sql("""
                INSERT INTO labs.conciliacao_estoque(organizacao_id,unidade_id,origem_id,registro_id,envio,vinculo_id,justificativa)
                VALUES(?,?,?,?,?,?,?)
                """).params(c.organizacaoId(),d.unidade(),pedido.origem(),id,d.envio(),vinculo,motivo).update();
        } catch (DuplicateKeyException e) {
            throw new Falha(CONFLICT,"Lote já conciliado. Atualize a lista.");
        }
        if (origem.arquivado()) {
            db.sql("UPDATE labs.registro SET encerrado=true WHERE id=?").param(id).update();
        }
        return id;
    }

    static String texto(String valor,int limite) {
        if (valor==null || valor.isBlank() || valor.length()>limite || valor.chars().anyMatch(Character::isISOControl))
            throw new Falha(BAD_REQUEST,"Confira o preenchimento dos campos.");
        return valor.strip();
    }

    @Transactional
    public UUID registrar(PortalCliente.Conta conta,UUID vinculo,String rotina,Pedido d) {
        var c="qualidade".equals(rotina)?qualidade(conta,vinculo,d.unidade(),"registrar_cq"):acesso(conta,vinculo,rotina);
        if (!"qualidade".equals(rotina)) validarUnidade(unidades(c),d.unidade());

        String acao=texto(d.acao(),12);
        String nota=d.nota()==null || d.nota().isBlank() ? "" : texto(d.nota(),240);
        int qtd=d.quantidade()==null ? 0 : d.quantidade();
        if (d.envio()==null || qtd<0 || qtd>100000000 || (!rotina.equals("reagentes") && qtd!=0)
                || (d.prazo()!=null && (d.prazo().getYear()<1900 || d.prazo().getYear()>9999)))
            throw new Falha(BAD_REQUEST,"Confira os dados informados.");
        UUID id=d.id();
        long revisao=1;
        LocalDate prazo=d.prazo();
        try {
            if (rotina.equals("reagentes")) return estoque.registrar(c,d,acao,nota,qtd);
            if (acao.equals("criar")) {
                if (prazo==null || id!=null) throw new Falha(BAD_REQUEST,"Confira o cadastro.");
                id=db.sql("""
                    INSERT INTO labs.registro(organizacao_id,unidade_id,rotina,nome,codigo,prazo,saldo)
                    VALUES (?,?,?,?,?,?,?) RETURNING id
                    """).params(c.organizacaoId(),d.unidade(),rotina,texto(d.nome(),100),texto(d.codigo(),60),
                        prazo,qtd).query(UUID.class).single();
            } else {
                var atual=db.sql(ITENS+" AND id=? FOR UPDATE").params(c.organizacaoId(),d.unidade(),rotina,id).query(Item.class).optional()
                    .orElseThrow(()->new Falha(NOT_FOUND,"Registro indisponível."));
                if (d.revisao()==null || d.revisao()!=atual.revisao())
                    throw new Falha(CONFLICT,"Registro alterado. Atualize a lista antes de continuar.");
                boolean agendar=acao.equals("agendar");
                if (atual.encerrado()!=acao.equals("reabrir") || (agendar && prazo==null)
                        || (!agendar && !acao.equals("encerrar") && !acao.equals("reabrir")))
                    throw new Falha(BAD_REQUEST,"Ação indisponível para este registro.");
                if (!agendar) prazo=atual.prazo();
                revisao=atual.revisao()+1;
                db.sql("UPDATE labs.registro SET prazo=?,encerrado=?,revisao=? WHERE id=?")
                    .params(prazo,acao.equals("encerrar"),revisao,id).update();
            }
            db.sql("""
                INSERT INTO labs.movimento(envio,registro_id,revisao,vinculo_id,acao,quantidade,prazo,nota)
                VALUES (?,?,?,?,?,?,?,?)
                """).params(d.envio(),id,revisao,vinculo,acao,qtd,prazo,nota).update();
            return id;
        } catch (DuplicateKeyException e) {
            throw new Falha(CONFLICT,"Cadastro ou envio já registrado. Atualize a lista.");
        }
    }
}
