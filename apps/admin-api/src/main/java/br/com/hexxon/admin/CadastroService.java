package br.com.hexxon.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class CadastroService {
    private final JdbcClient db;
    private final ObjectMapper mapper;

    CadastroService(JdbcClient db, ObjectMapper mapper) {
        this.db = db;
        this.mapper = mapper;
    }

    record Resultado(ConsultaLocal.Empresa empresa, boolean criada) {}
    static class PedidoDivergente extends RuntimeException {}

    @Transactional
    public Resultado cadastrar(Cadastro entrada, Seguranca.Conta conta) throws JsonProcessingException {
        // Mantém a autorização válida até o commit, inclusive se outro administrador revogar o acesso.
        var autor = db.sql("""
            SELECT email FROM admin.operador WHERE id=? AND versao=? AND ativo
            AND temporaria_ate IS NULL AND perfil IN ('ADMIN','COMERCIAL') FOR SHARE
            """).params(conta.id,conta.versao).query(String.class).optional()
            .orElseThrow(() -> new org.springframework.security.access.AccessDeniedException("Acesso alterado"));
        var c = entrada.validado();
        var dados = mapper.writeValueAsString(c);
        UUID org = UUID.randomUUID();
        int inseridos = db.sql("""
                INSERT INTO admin.pedido_cadastro(pedido_id,organizacao_id,dados)
                VALUES (?,?,?::jsonb) ON CONFLICT (pedido_id) DO NOTHING
                """).params(c.pedidoId(),org,dados).update();
        if (inseridos == 0) {
            org = db.sql("""
                    SELECT organizacao_id FROM admin.pedido_cadastro WHERE pedido_id=? AND dados=?::jsonb
                    """).params(c.pedidoId(),dados).query(UUID.class).optional().orElseThrow(PedidoDivergente::new);
        } else {
            criar(org,c,autor);
        }
        var empresa = db.sql("SELECT * FROM admin.resumo_empresa WHERE id=?")
                .param(org).query(ConsultaLocal.Empresa.class).single();
        return new Resultado(empresa, inseridos == 1);
    }

    private void criar(UUID org, Cadastro c, String autor) {
        UUID unidade = UUID.randomUUID();
        UUID pessoa = UUID.randomUUID();
        db.sql("INSERT INTO admin.organizacao(id,nome,endereco,tipo) VALUES (?,?,?,?)")
                .params(org,c.nome(),c.endereco(),c.tipo()).update();
        db.sql("INSERT INTO admin.unidade(id,organizacao_id,nome,principal) VALUES (?,?,?,true)")
                .params(unidade,org,c.unidade()).update();
        db.sql("INSERT INTO admin.pessoa(id,identidade,nome) VALUES (?,?,?)")
                .params(pessoa,"ficticio-"+pessoa,c.responsavel()).update();
        db.sql("""
                INSERT INTO admin.vinculo(organizacao_id,pessoa_id,unidade_id,papel)
                VALUES (?,?,?,'administrador')
                """).params(org,pessoa,unidade).update();
        db.sql("INSERT INTO admin.marca(organizacao_id,titulo,cor) VALUES (?,?,?)")
                .params(org,c.nome(),c.cor()).update();
        db.sql("INSERT INTO admin.identidade_visual(organizacao_id,cor_secundaria) VALUES (?,?)")
                .params(org,c.cor()).update();
        db.sql("INSERT INTO admin.dominio(nome,organizacao_id,finalidade) VALUES (?,?,'interno')")
                .params(c.endereco()+".example",org).update();
        if (c.labs()) {
            UUID assinatura = UUID.randomUUID();
            db.sql("""
                    INSERT INTO admin.assinatura(id,organizacao_id,plano,situacao,mensalidade_centavos)
                    VALUES (?,?,?,'pendente',?)
                    """).params(assinatura,org,c.plano(),c.mensalidadeCentavos()).update();
            db.sql("""
                    INSERT INTO admin.produto_contratado(organizacao_id,assinatura_id,produto)
                    VALUES (?,?,'labs')
                    """).params(org,assinatura).update();
            db.sql("""
                    INSERT INTO admin.implantacao(organizacao_id,assinatura_id,produto,pedido_externo,origem,situacao)
                    VALUES (?,?,'labs',?,'nova','pendente')
                    """).params(org,assinatura,c.pedidoId()).update();
        }
        if (c.projeto() != null) {
            db.sql("""
                    INSERT INTO admin.projeto_avulso(organizacao_id,tipo,criacao_centavos,manutencao_centavos)
                    VALUES (?,?,?,?)
                    """).params(org,c.projeto(),c.criacaoCentavos(),c.manutencaoCentavos()).update();
        }
        db.sql("INSERT INTO admin.evento(organizacao_id,autor,acao) VALUES (?,?,'cadastro de ensaio')")
                .params(org,autor).update();
    }
}
