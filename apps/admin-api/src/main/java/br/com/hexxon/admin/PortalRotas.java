package br.com.hexxon.admin;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

@Controller
class EntradaPortal {
    @GetMapping({"/portal","/portal/","/labs","/labs/","/labs/temperatura","/labs/cobas","/labs/acessos","/labs/qualidade","/labs/reagentes","/labs/equipamentos","/labs/equipamentos/interfaceamento","/labs/equipamentos/manutencao","/labs/relatorios","/labs/auditoria","/labs/pendencias-cq","/labs/recepcao"})
    String portal() { return "forward:/portal/index.html"; }
}

@RestController
class PortalRotas {
    private final PortalCliente portal;
    private final LabsEnsaio labs;

    private final PortalProdutos produtos;

    private final RotinasLabs rotinas;
    private static final String ROTINA="/portal/api/contextos/{vinculo}/produtos/labs/rotinas/{rotina}";

    PortalRotas(PortalCliente portal, LabsEnsaio labs, PortalProdutos produtos, RotinasLabs rotinas) {
        this.rotinas=rotinas;
        this.produtos = produtos;
        this.portal = portal;
        this.labs = labs;
    }

    record Aceite(String email, String codigo, String senha) {}
    record TrocaSenha(String atual, String nova) {
        @Override public String toString() { return "Troca de senha do portal"; }
    }
    record Revisao(Long revisao) {}
    record Sessao(String csrf, String email, boolean ficticio) {}

    private static void atualizarSessao(HttpServletRequest req, PortalCliente.Conta novaConta) {
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(novaConta, null, novaConta.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
        var sessao = req.getSession(false);
        if (sessao != null) sessao.setAttribute("HEXXON_PORTAL_CONTEXT", ctx);
    }

    @GetMapping("/portal/api/sessao")
    Sessao sessao(@AuthenticationPrincipal PortalCliente.Conta conta,CsrfToken csrf) {
        return new Sessao(csrf.getToken(),conta==null ? null : conta.getUsername(),true);
    }

    @PostMapping("/api/empresas/{org}/funcionarios/{vinculo}/convite")
    @ResponseStatus(HttpStatus.CREATED)
    PortalCliente.Convite emitir(@PathVariable UUID org, @PathVariable UUID vinculo,
                                 @RequestBody Revisao revisao, @AuthenticationPrincipal Seguranca.Conta conta) {
        return portal.emitir(org,vinculo,revisao.revisao(),conta);
    }

    @PostMapping("/api/empresas/{org}/funcionarios/{vinculo}/recuperacao")
    @ResponseStatus(HttpStatus.CREATED)
    PortalCliente.Convite emitirRecuperacao(@PathVariable UUID org, @PathVariable UUID vinculo,
                                            @RequestBody Revisao revisao, @AuthenticationPrincipal Seguranca.Conta conta) {
        return portal.emitirRecuperacao(org,vinculo,revisao.revisao(),conta);
    }

    @PostMapping("/portal/api/aceitar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void aceitar(@RequestBody Aceite aceite) {
        portal.aceitar(aceite.email(),aceite.codigo(),aceite.senha());
    }

    @PostMapping("/portal/api/recuperar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void recuperar(@RequestBody Aceite aceite) {
        portal.recuperar(aceite.email(),aceite.codigo(),aceite.senha());
    }

    @PostMapping("/portal/api/contextos/{vinculo}/senha")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void trocarSenha(@AuthenticationPrincipal PortalCliente.Conta conta, @PathVariable UUID vinculo,
                     @RequestBody TrocaSenha dados, HttpServletRequest req) {
        atualizarSessao(req, portal.trocarSenha(conta, vinculo, dados.atual(), dados.nova()));
    }

    @PostMapping("/portal/api/contextos/{vinculo}/revogar-sessoes")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revogarSessoes(@AuthenticationPrincipal PortalCliente.Conta conta, @PathVariable UUID vinculo,
                        HttpServletRequest req) {
        atualizarSessao(req, portal.revogarSessoes(conta, vinculo));
    }

    @GetMapping("/portal/api/contextos")
    List<PortalCliente.Contexto> contextos(@AuthenticationPrincipal PortalCliente.Conta conta) {
        return portal.contextos(conta);
    }

    @GetMapping("/portal/api/contextos/{vinculo}")
    PortalCliente.Area area(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo) {
        return portal.area(conta,vinculo);
    }

    @GetMapping("/portal/api/contextos/{vinculo}/produtos/{codigo}")
    PortalProdutos.Entrada entrar(@AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo, @PathVariable String codigo) {
        return produtos.entrar(conta,vinculo,codigo);
    }

    @GetMapping("/portal/api/contextos/{vinculo}/produtos/labs/painel")
    PortalProdutos.Painel painel(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo) {
        return produtos.painel(conta,vinculo);
    }

    @GetMapping("/portal/api/contextos/{vinculo}/produtos/labs/temperaturas")
    List<PortalProdutos.Linha> temperaturas(@AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo) {
        return produtos.temperaturas(conta,vinculo);
    }

    @GetMapping("/portal/api/contextos/{vinculo}/produtos/labs/pontos")
    List<PortalProdutos.Ponto> pontos(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo) {
        return produtos.pontos(conta,vinculo);
    }

    @PostMapping("/portal/api/contextos/{vinculo}/produtos/labs/{recurso:pontos|temperaturas}")
    @ResponseStatus(HttpStatus.CREATED)
    PortalProdutos.Recibo salvar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
            @PathVariable String recurso,@RequestBody PortalProdutos.Dados dados) {
        return produtos.salvar(conta,vinculo,recurso,dados);
    }

    @GetMapping("/portal/api/contextos/{vinculo}/produtos/labs/temperaturas/{formato:pdf|csv}")
    ResponseEntity<byte[]> exportar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
            @PathVariable String formato) {
        return ResponseEntity.ok().header("Content-Disposition","attachment; filename=temperaturas."+formato)
            .header("Content-Type",formato.equals("pdf")?"application/pdf":"text/csv;charset=UTF-8")
            .body(produtos.exportar(conta,vinculo,formato));
    }

    @GetMapping("/portal/api/contextos/{vinculo}/contrato")
    PortalCliente.Contrato contrato(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo) {
        return portal.contrato(conta,vinculo);
    }

    @GetMapping("/portal/api/contextos/{vinculo}/integracoes")
    LabsEnsaio.Integracoes integracoes(@AuthenticationPrincipal PortalCliente.Conta conta, @PathVariable UUID vinculo) {
        return labs.integracoes(conta, vinculo);
    }

    @GetMapping("/portal/api/contextos/{vinculo}/cobas")
    LabsEnsaio.Lote cobas(@AuthenticationPrincipal PortalCliente.Conta conta, @PathVariable UUID vinculo) {
        return labs.lote(conta, vinculo);
    }

    @GetMapping(ROTINA)
    RotinasLabs.Lista listar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
            @PathVariable String rotina,@RequestParam(required=false) UUID unidade) {
        return rotinas.listar(conta,vinculo,rotina,unidade);
    }

    @GetMapping(ROTINA+"/{id}/historico")
    List<RotinasLabs.Movimento> historico(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
            @PathVariable String rotina,@RequestParam UUID unidade,@PathVariable UUID id) {
        return rotinas.historico(conta,vinculo,rotina,unidade,id);
    }

    @PostMapping("/portal/api/contextos/{vinculo}/produtos/labs/rotinas/reagentes/conciliar")
    Map<String,UUID> conciliar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
            @RequestBody RotinasLabs.Conferencia pedido) {
        return Map.of("id",rotinas.conciliar(conta,vinculo,pedido));
    }

    @PostMapping(ROTINA)
    Map<String,UUID> registrar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
            @PathVariable String rotina,@RequestBody RotinasLabs.Pedido pedido) {
        return Map.of("id",rotinas.registrar(conta,vinculo,rotina,pedido));
    }

    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    ResponseEntity<Map<String,String>> repetido() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("erro","Cadastro ou envio já registrado. Atualize a lista."));
    }

    @ExceptionHandler(GestaoEmpresaService.Falha.class)
    ResponseEntity<Map<String,String>> falha(GestaoEmpresaService.Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));
    }
}
