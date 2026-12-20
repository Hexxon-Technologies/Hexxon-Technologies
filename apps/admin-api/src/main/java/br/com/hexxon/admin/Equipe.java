package br.com.hexxon.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Equipe {
    enum Perfil { ADMIN, COMERCIAL, CONSULTA }
    record Usuario(UUID id, String nome, String email, Perfil perfil, boolean ativo,
                   long versao, OffsetDateTime temporariaAte) {}
    record Evento(String autor, String alvo, String acao, OffsetDateTime instante) {}
    record Credencial(Usuario usuario, String temporaria) {}
    static class Falha extends RuntimeException {
        final HttpStatus status;
        Falha(HttpStatus status, String mensagem) { super(mensagem); this.status = status; }
    }

    private static final String CAMPOS = "id,nome,email,perfil,ativo,versao,temporaria_ate";
    private final JdbcClient db;
    private final PasswordEncoder encoder;
    private final String codigo;
    private final SecureRandom random = new SecureRandom();

    Equipe(JdbcClient db, PasswordEncoder encoder, @Value("${HX_SETUP}") String codigo) {
        this.db = db;
        this.encoder = encoder;
        if (codigo.length() < 20) throw new IllegalStateException("Inicialização local inválida");
        this.codigo = codigo;
    }

    boolean primeiraConta() {
        return db.sql("SELECT NOT EXISTS (SELECT FROM admin.operador)").query(Boolean.class).single();
    }

    List<Usuario> listar() {
        return db.sql("SELECT " + CAMPOS + " FROM admin.operador ORDER BY nome,email").query(Usuario.class).list();
    }

    List<Evento> historico() {
        return db.sql("""
            SELECT a.email AS autor, b.email AS alvo, h.acao, h.instante
            FROM admin.historico_acesso h JOIN admin.operador a ON a.id=h.autor
            JOIN admin.operador b ON b.id=h.alvo ORDER BY h.instante DESC LIMIT 50
            """).query(Evento.class).list();
    }

    void registrar(UUID autor, UUID alvo, String acao) {
        db.sql("INSERT INTO admin.historico_acesso(id,autor,alvo,acao) VALUES (?,?,?,?)")
            .params(UUID.randomUUID(),autor,alvo,acao).update();
    }

    private String senha(String valor) {
        int tamanho = valor == null ? 0 : valor.codePointCount(0,valor.length());
        if (tamanho < 15 || tamanho > 128 || valor.isBlank())
            throw new Falha(HttpStatus.BAD_REQUEST,"Use uma senha de 15 a 128 caracteres.");
        return encoder.encode(valor);
    }

    private String temporaria() {
        byte[] bytes = new byte[18];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private Usuario criar(String nome, String email, Perfil perfil, String segredo, boolean temporaria) {
        if (nome == null || nome.isBlank() || nome.length()>100 || nome.chars().anyMatch(Character::isISOControl)
                || email == null || email.length()>254 || !email.strip().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")
                || email.chars().anyMatch(Character::isISOControl) || perfil == null)
            throw new Falha(HttpStatus.BAD_REQUEST,"Confira o nome, o e-mail e o perfil.");
        return db.sql("""
            INSERT INTO admin.operador(id,nome,email,perfil,senha_hash,temporaria_ate)
            VALUES (?,?,?,?,?,CASE WHEN ? THEN now()+interval '24 hours' END)
            ON CONFLICT(email) DO NOTHING RETURNING
            """ + CAMPOS).params(UUID.randomUUID(),nome.strip(),email.strip().toLowerCase(Locale.ROOT),
                     perfil.name(),senha(segredo),temporaria)
            .query(Usuario.class).optional().orElseThrow(() ->
                new Falha(HttpStatus.CONFLICT,"Já há uma conta com esse e-mail."));
    }

    @Transactional
    public void iniciar(String chave,String nome,String email,String segredo) {
        if (chave == null || !MessageDigest.isEqual(codigo.getBytes(StandardCharsets.UTF_8),
                                                  chave.getBytes(StandardCharsets.UTF_8)))
            throw new Falha(HttpStatus.FORBIDDEN,"Confira o código de configuração deste ambiente.");
        // Serializa a criação inicial mesmo quando a tabela ainda está vazia.
        db.sql("SELECT pg_advisory_xact_lock(371912)").query((row,i) -> true).single();
        if (!primeiraConta()) throw new Falha(HttpStatus.CONFLICT,"A administração já foi configurada.");
        var primeiro = criar(nome,email,Perfil.ADMIN,segredo,false);
        registrar(primeiro.id(),primeiro.id(),"Criou a primeira conta");
    }

    @Transactional
    public Usuario validar(UUID id,long versao) {
        var u = db.sql("SELECT " + CAMPOS + " FROM admin.operador WHERE id=? FOR UPDATE")
            .param(id).query(Usuario.class).optional();
        if (u.isEmpty() || u.get().versao()!=versao)
            throw new Falha(HttpStatus.CONFLICT,"A conta mudou. Atualize a página e confira os dados.");
        return u.get();
    }

    // Duas alterações administrativas concorrentes devem observar os mesmos privilégios.
    private void administrador(Seguranca.Conta conta) {
        db.sql("SELECT pg_advisory_xact_lock(371912)").query((row,i) -> true).single();
        var u = validar(conta.id,conta.versao);
        if (u.perfil()!=Perfil.ADMIN || !u.ativo() || u.temporariaAte()!=null)
            throw new Falha(HttpStatus.FORBIDDEN,"Acesso revogado.");
    }

    @Transactional
    public Credencial adicionar(Seguranca.Conta conta,String nome,String email,Perfil perfil) {
        administrador(conta);
        var segredo = temporaria();
        var u = criar(nome,email,perfil,segredo,true);
        registrar(conta.id,u.id(),"Criou a conta · " + perfil);
        return new Credencial(u,segredo);
    }

    @Transactional
    public void alterar(Seguranca.Conta conta,UUID id,long versao,Perfil perfil,Boolean ativo) {
        administrador(conta);
        var atual = validar(id,versao);
        if (id.equals(conta.id) || perfil==null || ativo==null)
            throw new Falha(HttpStatus.BAD_REQUEST,"Use outra conta administrativa para alterar o próprio acesso.");
        if (perfil==atual.perfil() && ativo==atual.ativo()) return;
        db.sql("UPDATE admin.operador SET perfil=?,ativo=?,versao=versao+1 WHERE id=?")
            .params(perfil.name(),ativo,id).update();
        registrar(conta.id,id,"Alterou acesso · "+perfil+(ativo ? " · ativo" : " · suspenso"));
    }

    @Transactional
    public Credencial redefinir(Seguranca.Conta conta, UUID id, long versao) {
        administrador(conta);
        var u = validar(id,versao);
        if (id.equals(conta.id) || !u.ativo())
            throw new Falha(HttpStatus.BAD_REQUEST,"Selecione outra conta ativa.");
        var segredo = temporaria();
        var novo = db.sql("""
            UPDATE admin.operador SET senha_hash=?,temporaria_ate=now()+interval '24 hours',versao=versao+1
            WHERE id=? RETURNING
            """ + CAMPOS).params(senha(segredo),id).query(Usuario.class).single();
        registrar(conta.id,id,"Gerou senha temporária");
        return new Credencial(novo,segredo);
    }

    @Transactional
    public void trocar(Seguranca.Conta conta,String atual,String nova) {
        validar(conta.id,conta.versao);
        var hash = db.sql("SELECT senha_hash FROM admin.operador WHERE id=?").param(conta.id)
            .query(String.class).single();
        if (atual==null || !encoder.matches(atual,hash) || atual.equals(nova))
            throw new Falha(HttpStatus.BAD_REQUEST,"Confira a senha atual e escolha uma nova senha diferente.");
        db.sql("UPDATE admin.operador SET senha_hash=?,temporaria_ate=NULL,versao=versao+1 WHERE id=?")
            .params(senha(nova),conta.id).update();
        registrar(conta.id,conta.id,"Alterou a própria senha");
    }
}
