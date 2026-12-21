package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Contrato versionado de ingestão para estações locais (COBAS MIRA via COM5 ou TXT fechado).
 * Autenticação exclusiva por token revogável por estação (X-Estacao-Token ou Authorization: Bearer).
 * Organização e unidade são derivadas exclusivamente do cadastro da estação no servidor.
 */
@RestController
@RequestMapping("/api/interfaceamento/v1")
class InterfaceamentoEstacaoApi {
    private final InterfaceamentoService service;

    InterfaceamentoEstacaoApi(InterfaceamentoService service) {
        this.service = service;
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String, String>> erro(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro", f.getMessage()));
    }

    private InterfaceamentoService.EstacaoAuth autenticar(String headerToken, String authHeader) {
        String token = (headerToken != null && !headerToken.isBlank()) ? headerToken : authHeader;
        return service.autenticarEstacao(token);
    }

    @PostMapping("/heartbeat")
    InterfaceamentoService.HeartbeatResposta heartbeat(
            @RequestHeader(value = "X-Estacao-Token", required = false) String headerToken,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody(required = false) InterfaceamentoService.HeartbeatEntrada entrada) {
        var est = autenticar(headerToken, authHeader);
        return service.registrarHeartbeat(est, entrada);
    }

    @PostMapping("/eventos")
    ResponseEntity<InterfaceamentoService.EventoRecibo> eventos(
            @RequestHeader(value = "X-Estacao-Token", required = false) String headerToken,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody InterfaceamentoService.EventoEntrada entrada) {
        var est = autenticar(headerToken, authHeader);
        var recibo = service.ingerirEvento(est, entrada);
        return ResponseEntity.status(recibo.repetido() ? HttpStatus.OK : HttpStatus.CREATED).body(recibo);
    }

    @GetMapping("/eventos/{eventoId}/recibo")
    InterfaceamentoService.EventoRecibo recibo(
            @RequestHeader(value = "X-Estacao-Token", required = false) String headerToken,
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable String eventoId) {
        var est = autenticar(headerToken, authHeader);
        return service.consultarRecibo(est, eventoId);
    }
}
