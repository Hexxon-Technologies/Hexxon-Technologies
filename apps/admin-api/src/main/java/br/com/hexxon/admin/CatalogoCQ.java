package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import static org.springframework.http.HttpStatus.*;

@Component
class CatalogoCQ {
    private final JdbcClient db;
    CatalogoCQ(JdbcClient db) { this.db=db; }

    record Exame(UUID id,String nome,String medida,boolean ativo,int revisao) {}
    record Cadastro(String nome,String medida) {}
    record Mudanca(UUID id,int revisao,Boolean ativo) {}

    private static final String CONSULTA="""
        SELECT id,nome,medida,ativo,revisao FROM labs.cq_exame
        WHERE organizacao_id=? AND unidade_id=?
        """;

    List<Exame> listar(UUID empresa,UUID unidade) {
        return db.sql(CONSULTA+" ORDER BY ativo DESC,chave,medida")
            .params(empresa,unidade).query(Exame.class).list();
    }

    Exame criar(UUID empresa,UUID unidade,UUID vinculo,Cadastro dados,boolean reutilizar) {
        var nome=Qualidade.texto(dados.nome(),100,true);
        var medida=Qualidade.texto(dados.medida(),24,false);
        var novo=db.sql("""
            INSERT INTO labs.cq_exame(organizacao_id,unidade_id,nome,medida,vinculo_id)
            VALUES (?,?,?,?,?) ON CONFLICT (organizacao_id,unidade_id,chave,medida) DO NOTHING
            RETURNING id,nome,medida,ativo,revisao
            """).params(empresa,unidade,nome,medida,vinculo).query(Exame.class).optional();
        if (novo.isPresent()) return novo.get();
        if (!reutilizar) throw new Falha(CONFLICT,"Exame já cadastrado. Confira também os inativos.");
        return db.sql(CONSULTA+" AND chave=labs.cq_chave(?) AND medida=? FOR UPDATE")
            .params(empresa,unidade,nome,medida).query(Exame.class).single();
    }

    Exame alterar(UUID empresa,UUID unidade,UUID vinculo,Mudanca dados) {
        Qualidade.exigir(dados.id()!=null && dados.revisao()>0 && dados.ativo()!=null,"Confira o exame e a situação desejada.");
        return db.sql("""
            UPDATE labs.cq_exame SET ativo=?,revisao=revisao+1,vinculo_id=?,atualizado_em=clock_timestamp()
            WHERE organizacao_id=? AND unidade_id=? AND id=? AND revisao=? AND ativo<>?
            RETURNING id,nome,medida,ativo,revisao
            """).params(dados.ativo(),vinculo,empresa,unidade,dados.id(),dados.revisao(),dados.ativo())
            .query(Exame.class).optional().orElseThrow(()->new Falha(CONFLICT,"Exame indisponível ou já alterado. Atualize o catálogo."));
    }

    // A referência e a mudança de situação usam a mesma trava até o fim da transação.
    Exame bloquear(UUID empresa,UUID unidade,UUID id) {
        return db.sql(CONSULTA+" AND id=? FOR UPDATE").params(empresa,unidade,id)
            .query(Exame.class).optional().orElseThrow(()->new Falha(FORBIDDEN,"Exame indisponível nesta unidade."));
    }

    static void exigirAtivo(Exame exame) {
        if (!exame.ativo()) throw new Falha(CONFLICT,"Exame inativo. Consulte o catálogo de exames.");
    }

    Exame paraReferencia(UUID empresa,UUID unidade,UUID vinculo,Qualidade.Parametro p) {
        var exame=p.exameId()==null
            ? criar(empresa,unidade,vinculo,new Cadastro(p.nome(),p.medida()),true)
            : bloquear(empresa,unidade,p.exameId());
        exigirAtivo(exame);
        if (p.exameId()!=null) Qualidade.exigir((p.nome()==null || exame.nome().equals(p.nome()))
            && (p.medida()==null || exame.medida().equals(p.medida())),
            "O nome e a unidade de medida devem corresponder ao exame selecionado.");
        var conflito=db.sql("""
            SELECT fim FROM labs.cq_referencia
            WHERE material_id IS NULL AND exame_id=? AND labs.cq_chave(nivel)=labs.cq_chave(?) AND inicio<=? AND fim>=?
            ORDER BY fim DESC LIMIT 1
            """).params(exame.id(),p.nivel(),p.fim(),p.inicio()).query(LocalDate.class).optional();
        if (conflito.isPresent()) throw new Falha(CONFLICT,
            "Já existe uma referência para este exame e nível no período. Confira a vigência até "+
            conflito.get().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/uuuu"))+".");
        return exame;
    }
}
