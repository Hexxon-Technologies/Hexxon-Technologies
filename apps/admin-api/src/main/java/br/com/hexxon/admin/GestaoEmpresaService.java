package br.com.hexxon.admin;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class GestaoEmpresaService {
    static final List<String> MODULOS_LABS = List.of(
        "controle_qualidade",
        "estoque_reagentes",
        "manutencao_temperaturas",
        "integracao_cobas",
        "recepcao_resultados",
        "financeiro_ia"
    );
    static final Set<String> MODULOS_PADRAO = Set.of(
        "controle_qualidade",
        "estoque_reagentes",
        "manutencao_temperaturas"
    );
    static final List<String> PAPEIS = List.of("administrador", "tecnico", "recepcao", "financeiro");
    static final List<String> PERMISSOES = List.of(
        "gerir_equipe_unidades",
        "configurar_marca_dominios",
        "operar_qualidade_estoque", "conciliar_estoque",
        "consultar_cq", "registrar_cq", "corrigir_cq", "importar_cq", "anular_cq",
        "conferir_liberar_resultados",
        "lancar_atendimento_recepcao",
        "consultar_financeiro_faturamento"
    );
    private static final Map<String, Set<String>> PADROES = Map.of(
        "administrador", Set.copyOf(PERMISSOES),
        "tecnico", Set.of("operar_qualidade_estoque", "conferir_liberar_resultados"),
        "recepcao", Set.of("lancar_atendimento_recepcao"),
        "financeiro", Set.of("consultar_financeiro_faturamento")
    );
    private static final Set<String> CQ_LEGADO=Set.of("consultar_cq","registrar_cq","corrigir_cq","importar_cq");

    // Os clientes anteriores à V016 tinham uma única concessão para CQ e estoque.
    static boolean permitido(String papel,String chave,Map<String,Boolean> escolhas) {
        var padroes=PADROES.getOrDefault(papel,Set.of());
        String anterior=CQ_LEGADO.contains(chave)?"operar_qualidade_estoque":chave;
        return escolhas.getOrDefault(chave,escolhas.getOrDefault(anterior,padroes.contains(anterior)));
    }

    private static final String EMAIL_REGEX = "[^\\s@]+@[^\\s@]+\\.[^\\s@]+";
    private static final String DOMINIO_REGEX = "^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$";

    private final JdbcClient db;

    GestaoEmpresaService(JdbcClient db) {
        this.db = db;
    }

    static class Falha extends RuntimeException {
        final HttpStatus status;
        Falha(HttpStatus status, String mensagem) {
            super(mensagem);
            this.status = status;
        }
    }

    record IdentidadeVisual(
        String titulo, String corPrimaria, String corSecundaria, String tema,
        String sigla, String subtitulo, boolean portalResultados,
        String dominioInterno, String dominioPublico
    ) {}
    record Unidade(UUID id, String nome, String cidade, boolean principal, boolean ativa, long vinculosAtivos) {}
    record Funcionario(
        UUID vinculoId, UUID pessoaId, String nome, String identidade,
        UUID unidadeId, String unidadeNome, String papel, String cargo,
        boolean ativo, String convite, boolean acessoPortal
    ) {}
    record ModuloItem(String codigo, boolean habilitado) {}
    record AssinaturaInfo(
        UUID id, String plano, String situacao, long mensalidadeCentavos,
        String implantacaoSituacao, String implantacaoOrigem, List<ModuloItem> modulosLabs
    ) {}
    record ProjetoInfo(UUID id, String tipo, long criacaoCentavos, long manutencaoCentavos, boolean manutencaoAtiva) {}
    record ProdutoCatalogo(String codigo, boolean disponivel, boolean contratado) {}
    record Contratacao(AssinaturaInfo assinatura, ProjetoInfo projetoAvulso, List<ProdutoCatalogo> catalogoProdutos) {}
    record PermissaoItem(String papel, String permissao, boolean permitido) {}
    record EventoItem(long id, String autor, String acao, OffsetDateTime instante) {}
    record FichaEmpresa(
        UUID id, long revisao, String nome, String endereco, String tipo,
        String documento, String contatoEmail, String observacoes,
        String situacao, long mensalidadeVigenteCentavos,
        IdentidadeVisual identidadeVisual,
        List<Unidade> unidades,
        List<Funcionario> funcionarios,
        Contratacao contratacao,
        List<PermissaoItem> permissoes,
        List<EventoItem> eventos
    ) {}

    record AtualizarCadastro(Long revisao, String nome, String tipo, String documento, String contatoEmail, String observacoes) {}
    record AtualizarIdentidade(
        Long revisao, String titulo, String corPrimaria, String corSecundaria,
        String tema, String sigla, String subtitulo, Boolean portalResultados, String dominioPublico
    ) {}
    record NovaUnidade(Long revisao, String nome, String cidade, Boolean principal) {}
    record AtualizarUnidade(Long revisao, String nome, String cidade, Boolean principal, Boolean ativa) {}
    record NovoFuncionario(Long revisao, String nome, String email, UUID unidadeId, String papel, String cargo) {}
    record AtualizarFuncionario(
        Long revisao, String nome, UUID unidadeId, String papel,
        String cargo, Boolean ativo, String convite
    ) {}
    record AtualizarContratacao(
        Long revisao, Boolean labs, String plano, String assinaturaSituacao,
        Long mensalidadeCentavos, String implantacaoSituacao, List<String> modulosLabs,
        String projetoTipo, Long criacaoCentavos, Long manutencaoCentavos, Boolean manutencaoAtiva
    ) {}
    record AtualizarPermissoes(Long revisao, List<PermissaoItem> permissoes) {}

    private static boolean controle(String v) {
        return v.chars().anyMatch(Character::isISOControl);
    }

    private static String obrigatorio(String v, String campo, int max) {
        if (v == null || v.isBlank() || v.strip().length() > max || controle(v)) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Revise o campo " + campo + " (1 a " + max + " caracteres).");
        }
        return v.strip();
    }

    private static String opcional(String v, String campo, int max) {
        if (v == null) return "";
        if (v.strip().length() > max || v.chars().anyMatch(ch -> ch < 32 && ch != '\n' && ch != '\r' && ch != '\t')) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Revise o campo " + campo + " (até " + max + " caracteres).");
        }
        return v.strip();
    }

    private static String opcionalNulo(String v, String campo, int max) {
        if (v == null || v.isBlank()) return null;
        if (v.strip().length() > max || controle(v)) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Revise o campo " + campo + " (até " + max + " caracteres).");
        }
        return v.strip();
    }

    private static String emailValido(String v, boolean obrigatorio) {
        if (v == null || v.isBlank()) {
            if (obrigatorio) throw new Falha(HttpStatus.BAD_REQUEST, "Informe um e-mail válido.");
            return null;
        }
        var limpo = v.strip().toLowerCase(Locale.ROOT);
        if (limpo.length() > 254 || controle(limpo) || !limpo.matches(EMAIL_REGEX)) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Informe um e-mail válido.");
        }
        return limpo;
    }

    private static String corValida(String v, String campo) {
        if (v == null || !v.matches("#[0-9a-fA-F]{6}")) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Escolha uma cor válida (#RRGGBB) para " + campo + ".");
        }
        return v.toLowerCase(Locale.ROOT);
    }

    private static long centavos(Long v, String campo) {
        if (v == null || v < 0 || v > 100_000_000L) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Informe " + campo + " em centavos, de zero a R$ 1.000.000.");
        }
        return v;
    }

    String autorizar(Seguranca.Conta conta) {
        return db.sql("""
            SELECT email FROM admin.operador
            WHERE id=? AND versao=? AND ativo AND temporaria_ate IS NULL AND perfil IN ('ADMIN','COMERCIAL')
            FOR SHARE
            """).params(conta.id, conta.versao).query(String.class).optional()
            .orElseThrow(() -> new AccessDeniedException("Acesso alterado"));
    }

    void travarRevisao(UUID orgId, Long revisao) {
        if (revisao == null || revisao < 1) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Revisão inválida. Atualize a ficha da organização.");
        }
        var atual = db.sql("SELECT revisao FROM admin.organizacao WHERE id=? FOR UPDATE")
            .param(orgId).query(Long.class).optional()
            .orElseThrow(() -> new Falha(HttpStatus.NOT_FOUND, "Organização não encontrada."));
        if (atual != revisao.longValue()) {
            throw new Falha(HttpStatus.CONFLICT, "Os dados desta organização mudaram em outra sessão. Atualize a ficha e confira antes de salvar.");
        }
    }

    void concluir(UUID orgId, String autor, String acao) {
        db.sql("UPDATE admin.organizacao SET revisao=revisao+1 WHERE id=?").param(orgId).update();
        db.sql("INSERT INTO admin.evento(organizacao_id,autor,acao) VALUES (?,?,?)")
            .params(orgId, autor, acao).update();
    }

    @Transactional(readOnly = true)
    public FichaEmpresa buscar(UUID orgId) {
        return montarFicha(orgId);
    }

    private FichaEmpresa montarFicha(UUID orgId) {
        record Base(UUID id, long revisao, String nome, String endereco, String tipo,
                    String documento, String contatoEmail, String observacoes,
                    String situacao, long mensalidadeVigenteCentavos,
                    String titulo, String corPrimaria, String corSecundaria, String tema,
                    String sigla, String subtitulo, boolean portalResultados) {}
        var base = db.sql("""
            SELECT o.id, o.revisao, o.nome, o.endereco, o.tipo, o.documento, o.contato_email, o.observacoes,
                   p.situacao, p.mensalidade_centavos AS mensalidade_vigente_centavos,
                   coalesce(m.titulo, o.nome) AS titulo,
                   coalesce(m.cor, '#542f83') AS cor_primaria,
                   coalesce(iv.cor_secundaria, m.cor, '#39205c') AS cor_secundaria,
                   coalesce(iv.tema, 'claro') AS tema,
                   coalesce(iv.sigla, '') AS sigla,
                   coalesce(iv.subtitulo, '') AS subtitulo,
                   coalesce(iv.portal_resultados, true) AS portal_resultados
            FROM admin.organizacao o
            JOIN admin.painel p USING (endereco)
            LEFT JOIN admin.marca m ON m.organizacao_id=o.id
            LEFT JOIN admin.identidade_visual iv ON iv.organizacao_id=o.id
            WHERE o.id=?
            """).param(orgId).query(Base.class).optional()
            .orElseThrow(() -> new Falha(HttpStatus.NOT_FOUND, "Organização não encontrada."));

        String domInterno = db.sql("SELECT nome FROM admin.dominio WHERE organizacao_id=? AND finalidade='interno' ORDER BY nome LIMIT 1")
            .param(orgId).query(String.class).optional().orElse(base.endereco() + ".example");
        String domPublico = db.sql("SELECT nome FROM admin.dominio WHERE organizacao_id=? AND finalidade='publico' ORDER BY nome LIMIT 1")
            .param(orgId).query(String.class).optional().orElse(null);

        var unidades = db.sql("""
            SELECT u.id, u.nome, u.cidade, u.principal, u.ativa,
                   (SELECT count(*) FROM admin.vinculo v WHERE v.organizacao_id=u.organizacao_id AND v.unidade_id=u.id AND v.ativo) AS vinculos_ativos
            FROM admin.unidade u
            WHERE u.organizacao_id=?
            ORDER BY u.principal DESC, u.ativa DESC, u.nome, u.id
            """).param(orgId).query(Unidade.class).list();

        var funcionarios = db.sql("""
            SELECT v.id AS vinculo_id, p.id AS pessoa_id, coalesce(p.nome, p.identidade) AS nome, p.identidade,
                   v.unidade_id, u.nome AS unidade_nome, v.papel, v.cargo, v.ativo, v.convite, v.portal_aceito_em IS NOT NULL AS acesso_portal
            FROM admin.vinculo v
            JOIN admin.pessoa p ON p.id=v.pessoa_id
            LEFT JOIN admin.unidade u ON u.id=v.unidade_id
            WHERE v.organizacao_id=?
            ORDER BY v.ativo DESC, (v.papel='administrador') DESC, coalesce(p.nome, p.identidade), v.id
            """).param(orgId).query(Funcionario.class).list();

        record AssinaturaRow(UUID id, String plano, String situacao, long mensalidadeCentavos,
                             String implantacaoSituacao, String implantacaoOrigem) {}
        var assinaturaRow = db.sql("""
            SELECT a.id, a.plano, a.situacao, a.mensalidade_centavos,
                   i.situacao AS implantacao_situacao, i.origem AS implantacao_origem
            FROM admin.assinatura a
            LEFT JOIN admin.implantacao i ON i.assinatura_id=a.id AND i.produto='labs'
            WHERE a.organizacao_id=? AND a.situacao<>'encerrada'
            LIMIT 1
            """).param(orgId).query(AssinaturaRow.class).optional().orElse(null);

        AssinaturaInfo assinatura = null;
        Set<String> produtosContratados = new HashSet<>();
        if (assinaturaRow != null) {
            produtosContratados.addAll(db.sql("""
                SELECT produto FROM admin.produto_contratado WHERE organizacao_id=? AND assinatura_id=?
                """).params(orgId, assinaturaRow.id()).query(String.class).list());
            var modulosGravados = new HashMap<String, Boolean>();
            db.sql("""
                SELECT modulo, habilitado FROM admin.modulo_organizacao
                WHERE organizacao_id=? AND assinatura_id=? AND produto='labs'
                """).params(orgId, assinaturaRow.id()).query((rs, i) -> {
                    modulosGravados.put(rs.getString("modulo"), rs.getBoolean("habilitado"));
                    return null;
                }).list();
            var modulos = MODULOS_LABS.stream()
                .map(m -> new ModuloItem(m, modulosGravados.getOrDefault(m, MODULOS_PADRAO.contains(m))))
                .toList();
            assinatura = new AssinaturaInfo(
                assinaturaRow.id(), assinaturaRow.plano(), assinaturaRow.situacao(),
                assinaturaRow.mensalidadeCentavos(), assinaturaRow.implantacaoSituacao(),
                assinaturaRow.implantacaoOrigem(), modulos
            );
        }

        var projeto = db.sql("""
            SELECT id, tipo, criacao_centavos, manutencao_centavos, manutencao_ativa
            FROM admin.projeto_avulso WHERE organizacao_id=? ORDER BY id LIMIT 1
            """).param(orgId).query(ProjetoInfo.class).optional().orElse(null);

        record ProdRow(String codigo, boolean disponivel) {}
        var catalogo = db.sql("SELECT codigo, disponivel FROM admin.produto ORDER BY (codigo='labs') DESC, codigo")
            .query(ProdRow.class).list().stream()
            .map(p -> new ProdutoCatalogo(p.codigo(), p.disponivel(), produtosContratados.contains(p.codigo())))
            .toList();

        var permGravadas = new HashMap<String, Map<String,Boolean>>();
        db.sql("SELECT papel, permissao, permitido FROM admin.permissao_organizacao WHERE organizacao_id=?")
            .param(orgId).query((rs, i) -> {
                permGravadas.computeIfAbsent(rs.getString("papel"),k->new HashMap<>())
                    .put(rs.getString("permissao"),rs.getBoolean("permitido"));
                return null;
            }).list();
        var permissoes = new ArrayList<PermissaoItem>(PAPEIS.size() * PERMISSOES.size());
        for (var papel : PAPEIS) {
            var escolhas=permGravadas.getOrDefault(papel,Map.of());
            for (var perm : PERMISSOES) {
                permissoes.add(new PermissaoItem(papel,perm,permitido(papel,perm,escolhas)));
            }
        }

        var eventos = db.sql("""
            SELECT id, autor, acao, instante FROM admin.evento
            WHERE organizacao_id=? ORDER BY id DESC LIMIT 30
            """).param(orgId).query(EventoItem.class).list();

        return new FichaEmpresa(
            base.id(), base.revisao(), base.nome(), base.endereco(), base.tipo(),
            base.documento(), base.contatoEmail(), base.observacoes(),
            base.situacao(), base.mensalidadeVigenteCentavos(),
            new IdentidadeVisual(base.titulo(), base.corPrimaria(), base.corSecundaria(),
                base.tema(), base.sigla(), base.subtitulo(), base.portalResultados(), domInterno, domPublico),
            unidades, funcionarios,
            new Contratacao(assinatura, projeto, catalogo),
            permissoes, eventos
        );
    }

    @Transactional
    public FichaEmpresa atualizarCadastro(UUID orgId, AtualizarCadastro req, Seguranca.Conta conta) {
        var autor = autorizar(conta);
        travarRevisao(orgId, req.revisao());
        var nome = obrigatorio(req.nome(), "nome", 100);
        if (!"empresa".equals(req.tipo()) && !"autonomo".equals(req.tipo())) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Escolha empresa ou autônomo.");
        }
        var documento = opcionalNulo(req.documento(), "documento", 32);
        var contatoEmail = emailValido(req.contatoEmail(), false);
        var observacoes = opcional(req.observacoes(), "observações", 500);

        String nomeAnterior = db.sql("SELECT nome FROM admin.organizacao WHERE id=?")
            .param(orgId).query(String.class).single();
        db.sql("""
            UPDATE admin.organizacao SET nome=?, tipo=?, documento=?, contato_email=?, observacoes=?
            WHERE id=?
            """).params(nome, req.tipo(), documento, contatoEmail, observacoes, orgId).update();
        if (!nomeAnterior.equals(nome)) {
            db.sql("UPDATE admin.marca SET titulo=? WHERE organizacao_id=? AND titulo=?")
                .params(nome, orgId, nomeAnterior).update();
        }
        concluir(orgId, autor, "Atualizou cadastro");
        return montarFicha(orgId);
    }

    @Transactional
    public FichaEmpresa atualizarIdentidade(UUID orgId, AtualizarIdentidade req, Seguranca.Conta conta) {
        var autor = autorizar(conta);
        travarRevisao(orgId, req.revisao());
        var titulo = obrigatorio(req.titulo(), "título exibido", 100);
        var corPrimaria = corValida(req.corPrimaria(), "cor principal");
        var corSecundaria = corValida(req.corSecundaria(), "cor secundária");
        if (!"claro".equals(req.tema()) && !"escuro".equals(req.tema())) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Escolha tema claro ou escuro.");
        }
        if (req.portalResultados() == null) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Informe se o portal de resultados está habilitado.");
        }
        var sigla = opcional(req.sigla(), "sigla", 3).toUpperCase(Locale.ROOT);
        if (!sigla.isEmpty() && !sigla.matches("[A-Z0-9]{1,3}")) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Use até 3 letras ou números sem espaços na sigla.");
        }
        var subtitulo = opcional(req.subtitulo(), "subtítulo", 120);

        String domPublico = null;
        if (req.dominioPublico() != null && !req.dominioPublico().isBlank()) {
            domPublico = req.dominioPublico().strip().toLowerCase(Locale.ROOT);
            if (domPublico.length() > 253 || !domPublico.matches(DOMINIO_REGEX)) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Informe um domínio público válido (ex.: laboratorio.com.br).");
            }
            if (domPublico.equals("hexxon.com.br") || domPublico.endsWith(".hexxon.com.br")) {
                throw new Falha(HttpStatus.BAD_REQUEST, "O domínio público deve ser próprio do cliente, sem usar hexxon.com.br.");
            }
            record DomRow(UUID organizacaoId, String finalidade) {}
            var existente = db.sql("SELECT organizacao_id, finalidade FROM admin.dominio WHERE nome=?")
                .param(domPublico).query(DomRow.class).optional();
            if (existente.isPresent()) {
                if (!existente.get().organizacaoId().equals(orgId)) {
                    throw new Falha(HttpStatus.CONFLICT, "Este domínio público já está vinculado a outra organização.");
                }
                if ("interno".equals(existente.get().finalidade())) {
                    throw new Falha(HttpStatus.BAD_REQUEST, "Informe um domínio público diferente do endereço interno.");
                }
            }
        }

        db.sql("""
            INSERT INTO admin.marca(organizacao_id, titulo, cor) VALUES (?,?,?)
            ON CONFLICT (organizacao_id) DO UPDATE SET titulo=EXCLUDED.titulo, cor=EXCLUDED.cor
            """).params(orgId, titulo, corPrimaria).update();
        db.sql("""
            INSERT INTO admin.identidade_visual(organizacao_id, cor_secundaria, tema, sigla, subtitulo, portal_resultados)
            VALUES (?,?,?,?,?,?)
            ON CONFLICT (organizacao_id) DO UPDATE SET
                cor_secundaria=EXCLUDED.cor_secundaria,
                tema=EXCLUDED.tema,
                sigla=EXCLUDED.sigla,
                subtitulo=EXCLUDED.subtitulo,
                portal_resultados=EXCLUDED.portal_resultados
            """).params(orgId, corSecundaria, req.tema(), sigla, subtitulo, req.portalResultados()).update();

        String domAnterior = db.sql("SELECT nome FROM admin.dominio WHERE organizacao_id=? AND finalidade='publico'")
            .param(orgId).query(String.class).optional().orElse(null);
        if (domPublico == null) {
            if (domAnterior != null) {
                db.sql("DELETE FROM admin.dominio WHERE organizacao_id=? AND finalidade='publico'").param(orgId).update();
            }
        } else if (domAnterior == null) {
            db.sql("INSERT INTO admin.dominio(nome, organizacao_id, finalidade) VALUES (?,?,'publico')")
                .params(domPublico, orgId).update();
        } else if (!domAnterior.equals(domPublico)) {
            db.sql("UPDATE admin.dominio SET nome=?, verificado_em=NULL WHERE organizacao_id=? AND finalidade='publico'")
                .params(domPublico, orgId).update();
        }

        concluir(orgId, autor, "Atualizou identidade visual");
        return montarFicha(orgId);
    }

    @Transactional
    public FichaEmpresa criarUnidade(UUID orgId, NovaUnidade req, Seguranca.Conta conta) {
        var autor = autorizar(conta);
        travarRevisao(orgId, req.revisao());
        var nome = obrigatorio(req.nome(), "nome da unidade", 100);
        var cidade = opcional(req.cidade(), "cidade", 100);
        if (req.principal() == null) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Informe se a unidade é a principal.");
        }
        boolean existe = db.sql("SELECT EXISTS (SELECT FROM admin.unidade WHERE organizacao_id=? AND nome=?)")
            .params(orgId, nome).query(Boolean.class).single();
        if (existe) {
            throw new Falha(HttpStatus.CONFLICT, "Já existe uma unidade com esse nome nesta organização.");
        }
        boolean temPrincipal = db.sql("SELECT EXISTS (SELECT FROM admin.unidade WHERE organizacao_id=? AND principal)")
            .param(orgId).query(Boolean.class).single();
        boolean tornarPrincipal = req.principal() || !temPrincipal;
        if (tornarPrincipal && temPrincipal) {
            db.sql("UPDATE admin.unidade SET principal=false WHERE organizacao_id=? AND principal").param(orgId).update();
        }
        db.sql("INSERT INTO admin.unidade(id, organizacao_id, nome, cidade, principal, ativa) VALUES (?,?,?,?,?,true)")
            .params(UUID.randomUUID(), orgId, nome, cidade, tornarPrincipal).update();
        concluir(orgId, autor, "Adicionou unidade · " + nome);
        return montarFicha(orgId);
    }

    @Transactional
    public FichaEmpresa atualizarUnidade(UUID orgId, UUID unidadeId, AtualizarUnidade req, Seguranca.Conta conta) {
        var autor = autorizar(conta);
        travarRevisao(orgId, req.revisao());
        var nome = obrigatorio(req.nome(), "nome da unidade", 100);
        var cidade = opcional(req.cidade(), "cidade", 100);
        if (req.principal() == null || req.ativa() == null) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Informe se a unidade está ativa e se é a principal.");
        }
        record UniRow(boolean principal, boolean ativa) {}
        var atual = db.sql("SELECT principal, ativa FROM admin.unidade WHERE id=? AND organizacao_id=? FOR UPDATE")
            .params(unidadeId, orgId).query(UniRow.class).optional()
            .orElseThrow(() -> new Falha(HttpStatus.NOT_FOUND, "Unidade não encontrada nesta organização."));
        if (req.principal() && !req.ativa()) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Uma unidade inativa não pode ser a principal.");
        }
        boolean duplicado = db.sql("SELECT EXISTS (SELECT FROM admin.unidade WHERE organizacao_id=? AND nome=? AND id<>?)")
            .params(orgId, nome, unidadeId).query(Boolean.class).single();
        if (duplicado) {
            throw new Falha(HttpStatus.CONFLICT, "Já existe uma unidade com esse nome nesta organização.");
        }
        if (!req.ativa() && atual.ativa()) {
            long outrasAtivas = db.sql("SELECT count(*) FROM admin.unidade WHERE organizacao_id=? AND ativa AND id<>?")
                .params(orgId, unidadeId).query(Long.class).single();
            if (outrasAtivas == 0) {
                throw new Falha(HttpStatus.BAD_REQUEST, "A organização precisa manter ao menos uma unidade ativa.");
            }
        }

        boolean manterPrincipal = req.principal();
        if (atual.principal() && (!req.principal() || !req.ativa())) {
            UUID substituta = db.sql("""
                SELECT id FROM admin.unidade WHERE organizacao_id=? AND ativa AND id<>?
                ORDER BY nome, id LIMIT 1
                """).params(orgId, unidadeId).query(UUID.class).optional()
                .orElseThrow(() -> new Falha(HttpStatus.BAD_REQUEST, "A organização precisa manter ao menos uma unidade principal ativa."));
            db.sql("UPDATE admin.unidade SET principal=false WHERE id=?").param(unidadeId).update();
            db.sql("UPDATE admin.unidade SET principal=true WHERE id=?").param(substituta).update();
            manterPrincipal = false;
        } else if (!atual.principal() && req.principal()) {
            db.sql("UPDATE admin.unidade SET principal=false WHERE organizacao_id=? AND principal").param(orgId).update();
        }

        db.sql("UPDATE admin.unidade SET nome=?, cidade=?, principal=?, ativa=? WHERE id=? AND organizacao_id=?")
            .params(nome, cidade, manterPrincipal, req.ativa(), unidadeId, orgId).update();
        concluir(orgId, autor, "Atualizou unidade · " + nome + (req.ativa() ? "" : " (inativa)"));
        return montarFicha(orgId);
    }

    @Transactional
    public FichaEmpresa criarFuncionario(UUID orgId, NovoFuncionario req, Seguranca.Conta conta) {
        var autor = autorizar(conta);
        travarRevisao(orgId, req.revisao());
        var nome = obrigatorio(req.nome(), "nome do profissional", 100);
        var email = emailValido(req.email(), true);
        if (req.papel() == null || !PAPEIS.contains(req.papel())) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Escolha um papel válido para o profissional.");
        }
        var cargo = opcional(req.cargo(), "cargo", 100);
        if (req.unidadeId() != null) {
            boolean unidadeValida = db.sql("""
                SELECT EXISTS (SELECT FROM admin.unidade WHERE id=? AND organizacao_id=? AND ativa)
                """).params(req.unidadeId(), orgId).query(Boolean.class).single();
            if (!unidadeValida) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Selecione uma unidade ativa desta organização.");
            }
        }
        UUID pessoaId = db.sql("SELECT id FROM admin.pessoa WHERE identidade=?")
            .param(email).query(UUID.class).optional().orElse(null);
        if (pessoaId == null) {
            pessoaId = UUID.randomUUID();
            db.sql("INSERT INTO admin.pessoa(id, identidade, nome) VALUES (?,?,?)")
                .params(pessoaId, email, nome).update();
        }
        boolean vinculoExiste = db.sql("""
            SELECT EXISTS (
                SELECT FROM admin.vinculo
                WHERE organizacao_id=? AND pessoa_id=? AND unidade_id IS NOT DISTINCT FROM ? AND papel=?
            )
            """).params(orgId, pessoaId, req.unidadeId(), req.papel()).query(Boolean.class).single();
        if (vinculoExiste) {
            throw new Falha(HttpStatus.CONFLICT, "Este profissional já possui esse papel nessa unidade.");
        }
        db.sql("""
            INSERT INTO admin.vinculo(id, organizacao_id, pessoa_id, unidade_id, papel, cargo, ativo, convite)
            VALUES (?,?,?,?,?,?,true,'pendente')
            """).params(UUID.randomUUID(), orgId, pessoaId, req.unidadeId(), req.papel(), cargo).update();
        concluir(orgId, autor, "Vinculou funcionário · " + email + " (" + req.papel() + ")");
        return montarFicha(orgId);
    }

    @Transactional
    public FichaEmpresa atualizarFuncionario(UUID orgId, UUID vinculoId, AtualizarFuncionario req, Seguranca.Conta conta) {
        var autor = autorizar(conta);
        travarRevisao(orgId, req.revisao());
        var nome = obrigatorio(req.nome(), "nome do profissional", 100);
        if (req.papel() == null || !PAPEIS.contains(req.papel())) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Escolha um papel válido para o profissional.");
        }
        if (req.ativo() == null || req.convite() == null || !List.of("pendente", "aceito", "revogado").contains(req.convite())) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Informe uma situação e estado de convite válidos.");
        }
        if ("revogado".equals(req.convite()) && req.ativo()) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Convite revogado exige vínculo inativo.");
        }
        var cargo = opcional(req.cargo(), "cargo", 100);

        record VincRow(UUID pessoaId, UUID unidadeId, String papel, boolean ativo, String nomeAtual, String identidade) {}
        var atual = db.sql("""
            SELECT v.pessoa_id, v.unidade_id, v.papel, v.ativo, coalesce(p.nome, p.identidade) AS nome_atual, p.identidade
            FROM admin.vinculo v JOIN admin.pessoa p ON p.id=v.pessoa_id
            WHERE v.id=? AND v.organizacao_id=? FOR UPDATE OF v
            """).params(vinculoId, orgId).query(VincRow.class).optional()
            .orElseThrow(() -> new Falha(HttpStatus.NOT_FOUND, "Vínculo não encontrado nesta organização."));

        if (req.unidadeId() != null) {
            boolean mesmaUnidade = req.unidadeId().equals(atual.unidadeId());
            boolean unidadeValida = db.sql("""
                SELECT EXISTS (
                    SELECT FROM admin.unidade WHERE id=? AND organizacao_id=? AND (ativa OR ?)
                )
                """).params(req.unidadeId(), orgId, !req.ativo() && mesmaUnidade).query(Boolean.class).single();
            if (!unidadeValida) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Selecione uma unidade ativa desta organização.");
            }
        }
        boolean duplicado = db.sql("""
            SELECT EXISTS (
                SELECT FROM admin.vinculo
                WHERE organizacao_id=? AND pessoa_id=? AND unidade_id IS NOT DISTINCT FROM ? AND papel=? AND id<>?
            )
            """).params(orgId, atual.pessoaId(), req.unidadeId(), req.papel(), vinculoId).query(Boolean.class).single();
        if (duplicado) {
            throw new Falha(HttpStatus.CONFLICT, "Este profissional já possui esse papel nessa unidade.");
        }

        if (!nome.equals(atual.nomeAtual())) {
            boolean compartilhada = db.sql("""
                SELECT EXISTS (SELECT FROM admin.vinculo WHERE pessoa_id=? AND organizacao_id<>?)
                """).params(atual.pessoaId(), orgId).query(Boolean.class).single();
            if (compartilhada) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Este profissional participa de outras organizações; o nome global não pode ser alterado aqui.");
            }
            db.sql("UPDATE admin.pessoa SET nome=? WHERE id=?").params(nome, atual.pessoaId()).update();
        }

        db.sql("""
            UPDATE admin.vinculo SET unidade_id=?, papel=?, cargo=?, ativo=?, convite=?,
                portal_aceito_em=CASE WHEN ?='aceito' THEN portal_aceito_em ELSE NULL END
            WHERE id=? AND organizacao_id=?
            """).params(req.unidadeId(), req.papel(), cargo, req.ativo(), req.convite(), req.convite(), vinculoId, orgId).update();

        if (!req.ativo() || !"pendente".equals(req.convite())) {
            db.sql("DELETE FROM admin.convite_cliente WHERE vinculo_id=?").param(vinculoId).update();
        }

        long adminsAtivos = db.sql("""
            SELECT count(*) FROM admin.vinculo WHERE organizacao_id=? AND papel='administrador' AND ativo
            """).param(orgId).query(Long.class).single();
        if (adminsAtivos < 1) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Mantenha ao menos um administrador ativo na organização.");
        }

        concluir(orgId, autor, "Atualizou funcionário · " + atual.identidade() + (req.ativo() ? " (" + req.papel() + ")" : " (suspenso)"));
        return montarFicha(orgId);
    }

    @Transactional
    public FichaEmpresa atualizarContratacao(UUID orgId, AtualizarContratacao req, Seguranca.Conta conta) {
        var autor = autorizar(conta);
        travarRevisao(orgId, req.revisao());
        if (req.labs() == null) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Informe se o Hexxon Labs está incluído.");
        }
        String projetoTipo = (req.projetoTipo() == null || req.projetoTipo().isBlank()) ? null : req.projetoTipo().strip();
        if (!req.labs() && projetoTipo == null) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Mantenha ao menos o Hexxon Labs ou um projeto avulso.");
        }

        UUID assinaturaId = db.sql("SELECT id FROM admin.assinatura WHERE organizacao_id=? AND situacao<>'encerrada' LIMIT 1")
            .param(orgId).query(UUID.class).optional().orElse(null);
        UUID projetoId = db.sql("SELECT id FROM admin.projeto_avulso WHERE organizacao_id=? ORDER BY id LIMIT 1")
            .param(orgId).query(UUID.class).optional().orElse(null);

        if (!req.labs() && assinaturaId != null) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Para suspender um produto já contratado, altere a situação da assinatura para Pausada.");
        }
        if (projetoTipo == null && projetoId != null) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Mantenha o projeto registrado e desative a manutenção se necessário.");
        }

        String resumoAcao;
        if (req.labs()) {
            if (req.plano() == null || !List.of("mensalidade", "parceria", "teste").contains(req.plano())) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Escolha o plano do Hexxon Labs.");
            }
            if (req.assinaturaSituacao() == null || !List.of("pendente", "vigente", "pausada").contains(req.assinaturaSituacao())) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Escolha uma situação de assinatura válida.");
            }
            if (req.implantacaoSituacao() == null || !List.of("pendente", "em_preparacao", "ativa", "falha").contains(req.implantacaoSituacao())) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Escolha uma situação de implantação válida.");
            }
            long mensal = centavos(req.mensalidadeCentavos(), "mensalidade do Labs");
            if ("mensalidade".equals(req.plano()) != (mensal > 0)) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Somente o plano mensal exige e permite mensalidade positiva.");
            }
            if ("vigente".equals(req.assinaturaSituacao()) && "falha".equals(req.implantacaoSituacao())) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Não é possível manter a assinatura vigente enquanto a implantação estiver com falha.");
            }
            if (req.modulosLabs() == null || req.modulosLabs().isEmpty()) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Habilite ao menos um módulo do Hexxon Labs.");
            }
            var selecionados = new HashSet<String>(req.modulosLabs());
            for (var m : selecionados) {
                if (!MODULOS_LABS.contains(m)) {
                    throw new Falha(HttpStatus.BAD_REQUEST, "Módulo desconhecido: " + m);
                }
            }
            if (assinaturaId == null) {
                assinaturaId = UUID.randomUUID();
                db.sql("""
                    INSERT INTO admin.assinatura(id, organizacao_id, plano, situacao, mensalidade_centavos)
                    VALUES (?,?,?,?,?)
                    """).params(assinaturaId, orgId, req.plano(), req.assinaturaSituacao(), mensal).update();
                db.sql("INSERT INTO admin.produto_contratado(organizacao_id, assinatura_id, produto) VALUES (?,?,'labs')")
                    .params(orgId, assinaturaId).update();
                db.sql("""
                    INSERT INTO admin.implantacao(organizacao_id, assinatura_id, produto, pedido_externo, origem, situacao)
                    VALUES (?,?,'labs',?,'nova',?)
                    """).params(orgId, assinaturaId, UUID.randomUUID(), req.implantacaoSituacao()).update();
                resumoAcao = "Contratou Hexxon Labs · " + req.plano();
            } else {
                db.sql("UPDATE admin.assinatura SET plano=?, situacao=?, mensalidade_centavos=? WHERE id=? AND organizacao_id=?")
                    .params(req.plano(), req.assinaturaSituacao(), mensal, assinaturaId, orgId).update();
                db.sql("""
                    INSERT INTO admin.produto_contratado(organizacao_id, assinatura_id, produto)
                    VALUES (?,?,'labs') ON CONFLICT DO NOTHING
                    """).params(orgId, assinaturaId).update();
                int imp = db.sql("UPDATE admin.implantacao SET situacao=? WHERE organizacao_id=? AND assinatura_id=? AND produto='labs'")
                    .params(req.implantacaoSituacao(), orgId, assinaturaId).update();
                if (imp == 0) {
                    db.sql("""
                        INSERT INTO admin.implantacao(organizacao_id, assinatura_id, produto, pedido_externo, origem, situacao)
                        VALUES (?,?,'labs',?,'nova',?)
                        """).params(orgId, assinaturaId, UUID.randomUUID(), req.implantacaoSituacao()).update();
                }
                resumoAcao = "Atualizou contrato e módulos · " + req.assinaturaSituacao();
            }
            for (var modulo : MODULOS_LABS) {
                db.sql("""
                    INSERT INTO admin.modulo_organizacao(organizacao_id, assinatura_id, produto, modulo, habilitado, atualizado_em)
                    VALUES (?,?,'labs',?,?,now())
                    ON CONFLICT (organizacao_id, assinatura_id, produto, modulo)
                    DO UPDATE SET habilitado=EXCLUDED.habilitado, atualizado_em=now()
                    """).params(orgId, assinaturaId, modulo, selecionados.contains(modulo)).update();
            }
        } else {
            resumoAcao = "Atualizou projeto avulso";
        }

        if (projetoTipo != null) {
            if (!List.of("site", "software").contains(projetoTipo)) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Projeto deve ser site ou software.");
            }
            if (req.manutencaoAtiva() == null) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Informe se a manutenção do projeto está ativa.");
            }
            long criacao = centavos(req.criacaoCentavos(), "criação única");
            long manutencao = centavos(req.manutencaoCentavos(), "manutenção mensal");
            if (req.manutencaoAtiva() && manutencao == 0) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Informe um valor positivo de manutenção antes de ativá-la.");
            }
            if (projetoId == null) {
                db.sql("""
                    INSERT INTO admin.projeto_avulso(organizacao_id, tipo, criacao_centavos, manutencao_centavos, manutencao_ativa)
                    VALUES (?,?,?,?,?)
                    """).params(orgId, projetoTipo, criacao, manutencao, req.manutencaoAtiva()).update();
            } else {
                db.sql("""
                    UPDATE admin.projeto_avulso SET tipo=?, criacao_centavos=?, manutencao_centavos=?, manutencao_ativa=?
                    WHERE id=? AND organizacao_id=?
                    """).params(projetoTipo, criacao, manutencao, req.manutencaoAtiva(), projetoId, orgId).update();
            }
        }

        concluir(orgId, autor, resumoAcao);
        return montarFicha(orgId);
    }

    @Transactional
    public FichaEmpresa atualizarPermissoes(UUID orgId, AtualizarPermissoes req, Seguranca.Conta conta) {
        var autor = autorizar(conta);
        travarRevisao(orgId, req.revisao());
        if (req.permissoes() == null || req.permissoes().isEmpty()) {
            throw new Falha(HttpStatus.BAD_REQUEST, "Informe ao menos uma permissão para atualizar.");
        }
        var mapa = new LinkedHashMap<String, PermissaoItem>();
        for (var item : req.permissoes()) {
            if (item == null || item.papel() == null || item.permissao() == null
                    || !PAPEIS.contains(item.papel()) || !PERMISSOES.contains(item.permissao())) {
                throw new Falha(HttpStatus.BAD_REQUEST, "Papel ou permissão inválidos.");
            }
            if ("administrador".equals(item.papel()) && "gerir_equipe_unidades".equals(item.permissao()) && !item.permitido()) {
                throw new Falha(HttpStatus.BAD_REQUEST, "O papel administrador precisa manter a permissão de gerir equipe e unidades.");
            }
            mapa.put(item.papel() + ":" + item.permissao(), item);
        }
        for (var item : mapa.values()) {
            db.sql("""
                INSERT INTO admin.permissao_organizacao(organizacao_id, papel, permissao, permitido)
                VALUES (?,?,?,?)
                ON CONFLICT (organizacao_id, papel, permissao)
                DO UPDATE SET permitido=EXCLUDED.permitido
                """).params(orgId, item.papel(), item.permissao(), item.permitido()).update();
        }
        concluir(orgId, autor, "Atualizou permissões da organização");
        return montarFicha(orgId);
    }
}
