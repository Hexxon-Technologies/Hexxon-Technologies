package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import jakarta.servlet.http.HttpServletRequest;
import java.time.OffsetDateTime;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import static org.springframework.http.HttpStatus.*;

/**
 * Endpoints autenticados por token exclusivo da máquina para o App Coletor Local
 * (rodando no computador conectado ao COBAS MIRA via RS-232).
 */
@RestController
@RequestMapping("/api/coletor/cobas")
class ColetorController {
    private final JdbcClient db;
    private final InterfaceamentoMaquinas interfaceamento;

    ColetorController(JdbcClient db, InterfaceamentoMaquinas interfaceamento) {
        this.db = db;
        this.interfaceamento = interfaceamento;
    }

    record PayloadTxt(String conteudo) {}

    private InterfaceamentoMaquinas.MaquinaRow autenticar(HttpServletRequest req) {
        String auth = req.getHeader("Authorization");
        String token = null;
        if (auth != null && auth.startsWith("Bearer ")) {
            token = auth.substring(7).strip();
        } else {
            String header = req.getHeader("X-Machine-Token");
            if (header != null && !header.isBlank()) token = header.strip();
        }
        if (token == null || token.isBlank() || token.length() > 160) {
            throw new Falha(UNAUTHORIZED, "Token do coletor ausente ou inválido.");
        }
        String hash = InterfaceamentoMaquinas.sha256(token);
        return db.sql("""
            SELECT id, organizacao_id, unidade_id, nome, localizacao, modelo, ativo,
                   token_prefixo, porta_serial, baud_rate, data_bits, paridade, stop_bits,
                   timeout_bloco_ms, mapeamento_exames::text AS mapeamento_json,
                   ultimo_sinal, ultimo_ip
            FROM labs.interfaceamento_maquina
            WHERE token_hash=? AND ativo
            """).param(hash).query(InterfaceamentoMaquinas.MaquinaRow.class).optional()
            .orElseThrow(() -> new Falha(UNAUTHORIZED, "Token do coletor não reconhecido."));
    }

    private static String ip(HttpServletRequest req) {
        String fwd = req.getHeader("X-Forwarded-For");
        String raw = (fwd != null && !fwd.isBlank()) ? fwd.split(",")[0].strip() : req.getRemoteAddr();
        if (raw == null) return "";
        return raw.length() > 64 ? raw.substring(0, 64) : raw;
    }

    @PostMapping("/heartbeat")
    @Transactional
    public Map<String, Object> heartbeat(HttpServletRequest req) {
        var m = autenticar(req);
        db.sql("""
            UPDATE labs.interfaceamento_maquina
            SET ultimo_sinal=now(), ultimo_ip=?, atualizado_em=now()
            WHERE id=?
            """).params(ip(req), m.id()).update();
        return Map.of("ok", true, "maquina", m.nome(), "servidorEm", OffsetDateTime.now().toString());
    }

    @PostMapping(value = "/txt", consumes = "application/json")
    @Transactional
    public Map<String, Object> receberJson(HttpServletRequest req, @RequestBody PayloadTxt payload) {
        var m = autenticar(req);
        String conteudo = payload == null || payload.conteudo() == null ? "" : payload.conteudo();
        if (conteudo.isBlank() || conteudo.length() > 500_000) {
            throw new Falha(BAD_REQUEST, "Conteúdo TXT vazio ou excede o limite.");
        }
        return interfaceamento.gravarTxtEResultados(m, conteudo, "coletor", ip(req));
    }

    @PostMapping(value = "/txt", consumes = "text/plain")
    @Transactional
    public Map<String, Object> receberTexto(HttpServletRequest req, @RequestBody String conteudo) {
        var m = autenticar(req);
        if (conteudo == null || conteudo.isBlank() || conteudo.length() > 500_000) {
            throw new Falha(BAD_REQUEST, "Conteúdo TXT vazio ou excede o limite.");
        }
        return interfaceamento.gravarTxtEResultados(m, conteudo, "coletor", ip(req));
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String, String>> erro(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro", f.getMessage()));
    }
}
