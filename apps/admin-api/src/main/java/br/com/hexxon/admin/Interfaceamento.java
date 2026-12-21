package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/interfaceamento")
class Interfaceamento {
    private final InterfaceamentoService service;

    Interfaceamento(InterfaceamentoService service) {
        this.service = service;
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String, String>> erro(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro", f.getMessage()));
    }

    @GetMapping("/resumo")
    InterfaceamentoService.PainelInterfaceamento resumo(
            @AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,
            @RequestParam(required = false) UUID unidade,
            @RequestParam(required = false) UUID estacao,
            @RequestParam(required = false) String data) {
        return service.resumo(conta, vinculo, unidade, estacao, data);
    }

    @PostMapping("/estacoes")
    InterfaceamentoService.EstacaoCriada criarEstacao(
            @AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,
            @RequestBody InterfaceamentoService.CriarEstacaoPedido pedido) {
        return service.criarEstacao(conta, vinculo, pedido);
    }

    @PostMapping("/estacoes/{estacaoId}/config")
    Map<String, Object> atualizarEstacao(
            @AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,
            @PathVariable UUID estacaoId,
            @RequestBody InterfaceamentoService.AtualizarEstacaoPedido pedido) {
        return service.atualizarEstacao(conta, vinculo, estacaoId, pedido);
    }

    @PostMapping("/estacoes/{estacaoId}/rotacionar")
    InterfaceamentoService.EstacaoCriada rotacionar(
            @AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,
            @PathVariable UUID estacaoId) {
        return service.rotacionarToken(conta, vinculo, estacaoId);
    }

    @PostMapping("/estacoes/{estacaoId}/revogar")
    Map<String, Object> revogar(
            @AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,
            @PathVariable UUID estacaoId) {
        return service.revogarEstacao(conta, vinculo, estacaoId);
    }

    @PostMapping("/estacoes/{estacaoId}/mapas")
    Map<String, Object> salvarMapa(
            @AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,
            @PathVariable UUID estacaoId,
            @RequestBody InterfaceamentoService.MapaPedido pedido) {
        return service.salvarMapa(conta, vinculo, estacaoId, pedido);
    }

    @PostMapping("/estacoes/{estacaoId}/importar-txt")
    InterfaceamentoService.EventoRecibo importarTxt(
            @AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,
            @PathVariable UUID estacaoId,
            @RequestBody InterfaceamentoService.ImportarTxtPedido pedido) {
        return service.importarTxtPortal(conta, vinculo, estacaoId, pedido);
    }

    @GetMapping("/estacoes/{estacaoId}/txt")
    ResponseEntity<byte[]> baixarTxt(
            @AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,
            @PathVariable UUID estacaoId,
            @RequestParam(required = false) String data) {
        String txt = service.baixarTxtBruto(conta, vinculo, estacaoId, data);
        String dia = (data == null || data.isBlank()) ? "hoje" : data.replaceAll("[^0-9-]", "");
        return ResponseEntity.ok()
            .contentType(new MediaType("text", "plain", StandardCharsets.UTF_8))
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"COBAS-MIRA-" + dia + ".txt\"")
            .body(txt.getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping("/fichas/{fichaId}/conferir")
    Map<String, Object> conferir(
            @AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,
            @PathVariable UUID fichaId,
            @RequestBody InterfaceamentoService.ConferirPedido pedido) {
        return service.conferirFicha(conta, vinculo, fichaId, pedido);
    }

    @PostMapping("/fichas/{fichaId}/reabrir")
    Map<String, Object> reabrir(
            @AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,
            @PathVariable UUID fichaId,
            @RequestBody InterfaceamentoService.ReabrirPedido pedido) {
        return service.reabrirFicha(conta, vinculo, fichaId, pedido);
    }

    @PostMapping("/fichas/{fichaId}/lancar")
    Map<String, Object> lancar(
            @AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,
            @PathVariable UUID fichaId,
            @RequestBody InterfaceamentoService.LancarPedido pedido) {
        return service.registrarLancamento(conta, vinculo, fichaId, pedido);
    }
}
