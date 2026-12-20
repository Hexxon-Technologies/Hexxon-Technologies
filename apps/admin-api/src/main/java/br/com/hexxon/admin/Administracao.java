package br.com.hexxon.admin;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringBootApplication
public class Administracao {
    public static void main(String[] args) {
        SpringApplication.run(Administracao.class, args);
    }
}

@RestController
class ConsultaLocal {
    private final JdbcClient db;
    private final String ambiente;

    ConsultaLocal(JdbcClient db, @Value("${HX_ENV}") String ambiente) {
        if (!List.of("dev", "homologacao").contains(ambiente)) {
            throw new IllegalArgumentException("Use dev ou homologacao");
        }
        this.db = db;
        this.ambiente = ambiente;
    }

    record Resumo(String ambiente, boolean ficticio, List<Empresa> empresas) {}
    record Empresa(java.util.UUID id, String nome, String endereco, String tipo, String situacao,
                   long mensalidadeCentavos, String cor, String unidade, String responsavel,
                   String plano, String implantacao, long valorPlanoCentavos, boolean labs,
                   String projeto, long criacaoCentavos, long manutencaoCentavos) {}

    @GetMapping("/api/resumo")
    Resumo resumo() {
        var empresas = db.sql("""
            SELECT * FROM admin.resumo_empresa ORDER BY endereco
            """).query(Empresa.class).list();
        return new Resumo(ambiente, true, empresas);
    }
}
