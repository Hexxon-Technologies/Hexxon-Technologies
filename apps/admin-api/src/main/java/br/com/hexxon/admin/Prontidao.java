package br.com.hexxon.admin;

import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("railway")
class Prontidao {
    private final JdbcClient db;

    Prontidao(JdbcClient db) { this.db=db; }

    @GetMapping("/pronto")
    ResponseEntity<Void> pronto() {
        boolean pronto=db.sql("""
            SELECT current_user='hx_cadastro' AND EXISTS (
                SELECT FROM admin.produto WHERE codigo='labs' AND disponivel)
                AND has_column_privilege(current_user,'labs.registro','em_uso','SELECT')
            """).query(Boolean.class).single();
        return ResponseEntity.status(pronto ? 200 : 503).build();
    }
}
