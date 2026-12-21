package br.com.hexxon.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class PortalCliente {
    static final String FINANCEIRO = "consultar_financeiro_faturamento";
    private static final Map<String, String> MODULOS = Map.of(
        "controle_qualidade", "consultar_cq",
        "estoque_reagentes", "operar_qualidade_estoque",
        "manutencao_temperaturas", "operar_qualidade_estoque",
        "integracao_cobas", "conferir_liberar_resultados",
        "recepcao_resultados", "lancar_atendimento_recepcao",
        "financeiro_ia", FINANCEIRO
    );

    static final class Conta extends User {
        final UUID pessoa;
        final int versao;
        Conta(UUID pessoa, String email, String hash, int versao) {
            super(email, hash, List.of(new SimpleGrantedAuthority("CLIENTE")));
            this.pessoa = pessoa;
            this.versao = versao;
        }
    }

    record Convite(String codigo, OffsetDateTime expiraEm, long revisao) {}
    record Vinculo(UUID id, UUID organizacaoId, UUID pessoaId, String email, boolean ativo,
                   boolean unidadeAtiva, String convite, OffsetDateTime portalAceitoEm) {}
    record Contexto(UUID vinculoId, UUID organizacaoId, String empresa, UUID unidadeId, String unidade,
                    String papel, String cor, String sigla, boolean piloto) {}
    record Area(Contexto contexto, List<String> permissoes, List<String> modulosLabs,
                boolean labsDisponivel, boolean podeConsultarContrato) {}
    record Contrato(String situacao, long mensalidadeCentavos) {}

    private static final String CONTEXTOS = """
        SELECT v.id AS vinculo_id, o.id AS organizacao_id, o.nome AS empresa, v.unidade_id,
               u.nome AS unidade, v.papel, coalesce(m.cor,'#542f83') AS cor,
               coalesce(iv.sigla,'') AS sigla, o.endereco='bio-demo' AS piloto
        FROM admin.vinculo v JOIN admin.organizacao o ON o.id=v.organizacao_id
        LEFT JOIN admin.unidade u ON u.id=v.unidade_id
        LEFT JOIN admin.marca m ON m.organizacao_id=o.id
        LEFT JOIN admin.identidade_visual iv ON iv.organizacao_id=o.id
        WHERE v.pessoa_id=? AND v.ativo AND v.convite='aceito' AND v.portal_aceito_em IS NOT NULL
            AND (v.unidade_id IS NULL OR u.ativa)
        """;

    private final JdbcClient db;
    private final PasswordEncoder encoder;
    private final GestaoEmpresaService gestao;
    private final SecureRandom random = new SecureRandom();

    PortalCliente(JdbcClient db, PasswordEncoder encoder, GestaoEmpresaService gestao) {
        this.db = db;
        this.encoder = encoder;
        this.gestao = gestao;
    }

    private static String resumo(String codigo) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(codigo.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static GestaoEmpresaService.Falha falha(HttpStatus status, String mensagem) {
        return new GestaoEmpresaService.Falha(status, mensagem);
    }

    private Vinculo vinculo(UUID org, UUID id) {
        return db.sql("""
            SELECT v.id, v.organizacao_id, v.pessoa_id, p.identidade AS email, v.ativo,
                   (v.unidade_id IS NULL OR u.ativa) AS unidade_ativa, v.convite, v.portal_aceito_em
            FROM admin.vinculo v JOIN admin.pessoa p ON p.id=v.pessoa_id
            LEFT JOIN admin.unidade u ON u.id=v.unidade_id WHERE v.organizacao_id=? AND v.id=?
            """).params(org,id).query(Vinculo.class).optional()
            .orElseThrow(() -> falha(HttpStatus.NOT_FOUND, "Vínculo indisponível."));
    }

    @Transactional
    public Convite emitir(UUID org, UUID id, Long revisao, Seguranca.Conta operador) {
        var autor = gestao.autorizar(operador);
        gestao.travarRevisao(org,revisao);
        var v = vinculo(org,id);
        if (!v.ativo() || !v.unidadeAtiva() || "revogado".equals(v.convite())
                || !v.email().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            throw falha(HttpStatus.BAD_REQUEST, "Use um vínculo ativo com e-mail e unidade ativa.");
        }
        if ("aceito".equals(v.convite()) && v.portalAceitoEm()!=null)
            throw falha(HttpStatus.CONFLICT, "Este vínculo já tem acesso ao portal.");

        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        var codigo = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var expira = db.sql("""
            INSERT INTO admin.convite_cliente(vinculo_id,resumo,expira_em)
            VALUES (?,?,now()+interval '24 hours')
            ON CONFLICT(vinculo_id) DO UPDATE SET resumo=excluded.resumo,expira_em=excluded.expira_em
            RETURNING expira_em
            """).params(id,resumo(codigo)).query(OffsetDateTime.class).single();
        db.sql("UPDATE admin.vinculo SET convite='pendente', portal_aceito_em=NULL WHERE id=?").param(id).update();
        gestao.concluir(org,autor,"Gerou convite do portal · " + v.email());
        return new Convite(codigo,expira,revisao+1);
    }

    @Transactional
    public void aceitar(String email, String codigo, String senha) {
        if (email == null || email.length()>254 || codigo == null || !codigo.matches("[A-Za-z0-9_-]{32}")
                || senha == null || senha.length()>256 || senha.isBlank() || senha.codePointCount(0,senha.length())<15
                || senha.codePointCount(0,senha.length())>128)
            throw falha(HttpStatus.BAD_REQUEST,"Confira o e-mail, o código e a senha de 15 a 128 caracteres.");

        record Alvo(UUID id, UUID org) {}
        var digest = resumo(codigo);
        var erro = falha(HttpStatus.FORBIDDEN,"Confira o e-mail, a senha e a validade do convite.");
        var alvo = db.sql("""
            SELECT v.id, v.organizacao_id AS org FROM admin.convite_cliente c
            JOIN admin.vinculo v ON v.id=c.vinculo_id WHERE c.resumo=? AND c.expira_em>clock_timestamp()
            """).param(digest).query(Alvo.class).optional().orElseThrow(() -> erro);
        db.sql("SELECT revisao FROM admin.organizacao WHERE id=? FOR UPDATE").param(alvo.org()).query(Long.class).single();
        var v = vinculo(alvo.org(),alvo.id());
        if (!v.ativo() || !v.unidadeAtiva() || !"pendente".equals(v.convite())
                || !v.email().equals(email.strip().toLowerCase(Locale.ROOT))) throw erro;
        int consumido = db.sql("""
            DELETE FROM admin.convite_cliente WHERE vinculo_id=? AND resumo=? AND expira_em>clock_timestamp()
            """).params(v.id(),digest).update();
        if (consumido!=1) throw erro;

        // Serializa o cadastro da mesma pessoa em convites de organizações diferentes.
        db.sql("SELECT id FROM admin.pessoa WHERE id=? FOR UPDATE").param(v.pessoaId()).query(UUID.class).single();
        var atual = db.sql("SELECT senha_hash FROM admin.conta_cliente WHERE pessoa_id=?")
            .param(v.pessoaId()).query(String.class).optional();
        if (atual.isPresent()) {
            if (!encoder.matches(senha,atual.get())) throw erro;
        } else {
            db.sql("INSERT INTO admin.conta_cliente(pessoa_id,senha_hash) VALUES (?,?)")
                .params(v.pessoaId(),encoder.encode(senha)).update();
        }

        db.sql("UPDATE admin.vinculo SET convite='aceito',portal_aceito_em=clock_timestamp() WHERE id=?")
            .param(v.id()).update();
        gestao.concluir(v.organizacaoId(),v.email(),"Aceitou convite do portal");
    }

    private static void validarSenha(String senha) {
        if (senha == null || senha.length()>256 || senha.isBlank()
                || senha.codePointCount(0,senha.length())<15 || senha.codePointCount(0,senha.length())>128)
            throw falha(HttpStatus.BAD_REQUEST,"Use uma senha de 15 a 128 caracteres.");
    }

    @Transactional
    public Convite emitirRecuperacao(UUID org, UUID id, Long revisao, Seguranca.Conta operador) {
        var autor = gestao.autorizar(operador);
        gestao.travarRevisao(org,revisao);
        var v = vinculo(org,id);
        if (!v.ativo() || !v.unidadeAtiva() || !"aceito".equals(v.convite()) || v.portalAceitoEm()==null
                || !v.email().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            throw falha(HttpStatus.BAD_REQUEST,"A recuperação exige vínculo ativo com acesso ao portal já aceito.");
        }
        db.sql("SELECT id FROM admin.pessoa WHERE id=? FOR UPDATE").param(v.pessoaId()).query(UUID.class).single();
        if (!db.sql("SELECT EXISTS(SELECT FROM admin.conta_cliente WHERE pessoa_id=?)")
                .param(v.pessoaId()).query(Boolean.class).single()) {
            throw falha(HttpStatus.CONFLICT,"Esta conta ainda não concluiu o primeiro acesso ao portal.");
        }
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        var codigo = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var expira = db.sql("""
            INSERT INTO admin.recuperacao_cliente(pessoa_id,resumo,expira_em)
            VALUES (?,?,now()+interval '2 hours')
            ON CONFLICT(pessoa_id) DO UPDATE SET resumo=excluded.resumo,expira_em=excluded.expira_em
            RETURNING expira_em
            """).params(v.pessoaId(),resumo(codigo)).query(OffsetDateTime.class).single();
        db.sql("UPDATE admin.conta_cliente SET versao=versao+1 WHERE pessoa_id=?").param(v.pessoaId()).update();
        gestao.concluir(org,autor,"Gerou código de recuperação do portal · " + v.email());
        return new Convite(codigo,expira,revisao+1);
    }

    @Transactional
    public void recuperar(String email, String codigo, String novaSenha) {
        if (email == null || email.length()>254 || codigo == null || !codigo.matches("[A-Za-z0-9_-]{32}"))
            throw falha(HttpStatus.BAD_REQUEST,"Confira o e-mail, o código de recuperação e a nova senha.");
        validarSenha(novaSenha);
        String emailNorm = email.strip().toLowerCase(Locale.ROOT);
        String digest = resumo(codigo);
        var erro = falha(HttpStatus.FORBIDDEN,"Confira o e-mail e a validade do código de recuperação.");
        var pessoaId = db.sql("""
            SELECT r.pessoa_id FROM admin.recuperacao_cliente r
            JOIN admin.pessoa p ON p.id=r.pessoa_id
            WHERE r.resumo=? AND r.expira_em>clock_timestamp() AND p.identidade=?
            """).params(digest,emailNorm).query(UUID.class).optional().orElseThrow(() -> erro);
        db.sql("SELECT id FROM admin.pessoa WHERE id=? FOR UPDATE").param(pessoaId).query(UUID.class).single();
        int consumido = db.sql("""
            DELETE FROM admin.recuperacao_cliente WHERE pessoa_id=? AND resumo=? AND expira_em>clock_timestamp()
            """).params(pessoaId,digest).update();
        if (consumido!=1) throw erro;
        var orgs = db.sql("""
            SELECT DISTINCT v.organizacao_id FROM admin.vinculo v
            LEFT JOIN admin.unidade u ON u.id=v.unidade_id
            WHERE v.pessoa_id=? AND v.ativo AND v.convite='aceito' AND v.portal_aceito_em IS NOT NULL
              AND (v.unidade_id IS NULL OR u.ativa)
            """).param(pessoaId).query(UUID.class).list();
        if (orgs.isEmpty()) throw erro;
        db.sql("UPDATE admin.conta_cliente SET senha_hash=?, versao=versao+1 WHERE pessoa_id=?")
            .params(encoder.encode(novaSenha),pessoaId).update();
        for (UUID orgId : orgs) gestao.concluir(orgId,emailNorm,"Redefiniu senha do portal via código de recuperação");
    }

    @Transactional
    public Conta trocarSenha(Conta conta, UUID vinculo, String atual, String nova) {
        var c = exigirContexto(conta,vinculo);
        if (atual == null || atual.isBlank() || atual.length()>256)
            throw falha(HttpStatus.BAD_REQUEST,"Informe sua senha atual.");
        validarSenha(nova);
        db.sql("SELECT id FROM admin.pessoa WHERE id=? FOR UPDATE").param(conta.pessoa).query(UUID.class).single();
        record Dados(String senhaHash, int versao) {}
        var dados = db.sql("SELECT senha_hash, versao FROM admin.conta_cliente WHERE pessoa_id=?")
            .param(conta.pessoa).query(Dados.class).single();
        if (!encoder.matches(atual,dados.senhaHash()))
            throw falha(HttpStatus.FORBIDDEN,"Senha atual incorreta.");
        if (encoder.matches(nova,dados.senhaHash()))
            throw falha(HttpStatus.BAD_REQUEST,"Escolha uma nova senha diferente da atual.");
        String novoHash = encoder.encode(nova);
        int novaVersao = db.sql("""
            UPDATE admin.conta_cliente SET senha_hash=?, versao=versao+1 WHERE pessoa_id=? RETURNING versao
            """).params(novoHash,conta.pessoa).query(Integer.class).single();
        db.sql("DELETE FROM admin.recuperacao_cliente WHERE pessoa_id=?").param(conta.pessoa).update();
        gestao.concluir(c.organizacaoId(),conta.getUsername(),"Alterou a própria senha do portal");
        return new Conta(conta.pessoa,conta.getUsername(),novoHash,novaVersao);
    }

    @Transactional
    public Conta revogarSessoes(Conta conta, UUID vinculo) {
        var c = exigirContexto(conta,vinculo);
        db.sql("SELECT id FROM admin.pessoa WHERE id=? FOR UPDATE").param(conta.pessoa).query(UUID.class).single();
        record Dados(String senhaHash, int versao) {}
        var dados = db.sql("""
            UPDATE admin.conta_cliente SET versao=versao+1 WHERE pessoa_id=? RETURNING senha_hash, versao
            """).param(conta.pessoa).query(Dados.class).single();
        gestao.concluir(c.organizacaoId(),conta.getUsername(),"Encerrou outras sessões do portal");
        return new Conta(conta.pessoa,conta.getUsername(),dados.senhaHash(),dados.versao());
    }

    Conta autenticar(String email) {
        return db.sql("""
            SELECT p.id, p.identidade, c.senha_hash, c.versao FROM admin.conta_cliente c JOIN admin.pessoa p ON p.id=c.pessoa_id
            WHERE p.identidade=?
            """).param(email.strip().toLowerCase(Locale.ROOT))
            .query((r,i) -> new Conta(r.getObject("id",UUID.class),r.getString("identidade"),
                r.getString("senha_hash"),r.getInt("versao")))
            .optional().filter(c -> !contextos(c).isEmpty())
            .orElseThrow(() -> new UsernameNotFoundException("Acesso inválido"));
    }

    List<Contexto> contextos(Conta conta) {
        return db.sql(CONTEXTOS + " ORDER BY o.nome,u.nome,v.papel,v.id")
            .param(conta.pessoa).query(Contexto.class).list();
    }

    private Contexto exigirContexto(Conta conta, UUID vinculo) {
        return db.sql(CONTEXTOS + " AND v.id=?").params(conta.pessoa,vinculo).query(Contexto.class).optional()
            .orElseThrow(() -> falha(HttpStatus.NOT_FOUND,"Vínculo indisponível."));
    }

    private List<String> permissoes(Contexto contexto) {
        record Permissao(String chave, boolean permitido) {}
        var alteradas = db.sql("""
            SELECT permissao AS chave, permitido FROM admin.permissao_organizacao WHERE organizacao_id=? AND papel=?
            """).params(contexto.organizacaoId(),contexto.papel()).query(Permissao.class).list().stream()
            .collect(Collectors.toMap(Permissao::chave,Permissao::permitido));
        boolean consulta=GestaoEmpresaService.permitido(contexto.papel(),"consultar_cq",alteradas);
        return GestaoEmpresaService.PERMISSOES.stream()
            .filter(p -> consulta || !p.endsWith("_cq"))
            .filter(p -> !p.equals("conciliar_estoque") ||
                GestaoEmpresaService.permitido(contexto.papel(),"operar_qualidade_estoque",alteradas))
            .filter(p -> GestaoEmpresaService.permitido(contexto.papel(),p,alteradas)).toList();
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Area area(Conta conta, UUID vinculo) {
        var c = exigirContexto(conta,vinculo);
        var permissoes = permissoes(c);
        var contrato = db.sql("""
            SELECT i.assinatura_id FROM admin.implantacao i
            JOIN admin.assinatura a ON a.id=i.assinatura_id AND a.organizacao_id=i.organizacao_id
            JOIN admin.produto p ON p.codigo=i.produto
            WHERE i.organizacao_id=? AND i.produto='labs' AND i.situacao='ativa' AND a.situacao='vigente' AND p.disponivel
            """).param(c.organizacaoId()).query(UUID.class).optional();
        List<String> modulos = List.of();
        if (contrato.isPresent()) {
            record Modulo(String codigo, boolean habilitado) {}
            var configurados = db.sql("""
                SELECT modulo AS codigo, habilitado FROM admin.modulo_organizacao
                WHERE organizacao_id=? AND assinatura_id=? AND produto='labs'
                """).params(c.organizacaoId(),contrato.get()).query(Modulo.class).list().stream()
                .collect(Collectors.toMap(Modulo::codigo,Modulo::habilitado));
            modulos = GestaoEmpresaService.MODULOS_LABS.stream()
                .filter(m -> configurados.getOrDefault(m,GestaoEmpresaService.MODULOS_PADRAO.contains(m)))
                .filter(m -> permissoes.contains(MODULOS.get(m))).toList();
        }
        return new Area(c,permissoes,modulos,contrato.isPresent(),podeConsultarContrato(c,permissoes));
    }

    // Valores de toda a organização exigem vínculo com escopo de todas as unidades.
    private static boolean podeConsultarContrato(Contexto c, List<String> permissoes) {
        return c.unidadeId()==null && permissoes.contains(FINANCEIRO);
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Contrato contrato(Conta conta, UUID vinculo) {
        var c = exigirContexto(conta,vinculo);
        if (!podeConsultarContrato(c,permissoes(c)))
            throw falha(HttpStatus.FORBIDDEN,"Este vínculo não pode consultar o contrato.");
        return db.sql("""
            SELECT situacao, mensalidade_centavos FROM admin.resumo_empresa WHERE id=?
            """).param(c.organizacaoId()).query(Contrato.class).single();
    }
}
