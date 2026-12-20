package br.com.hexxon.admin;

import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequestMapping("/api/empresas/{id}")
class GestaoEmpresas {
    private final GestaoEmpresaService service;

    GestaoEmpresas(GestaoEmpresaService service) {
        this.service = service;
    }

    @GetMapping
    GestaoEmpresaService.FichaEmpresa buscar(@PathVariable UUID id) {
        return service.buscar(id);
    }

    @PutMapping(path = "/cadastro", consumes = "application/json")
    GestaoEmpresaService.FichaEmpresa cadastro(@PathVariable UUID id,
            @RequestBody GestaoEmpresaService.AtualizarCadastro req,
            @AuthenticationPrincipal Seguranca.Conta conta) {
        return service.atualizarCadastro(id, req, conta);
    }

    @PutMapping(path = "/identidade-visual", consumes = "application/json")
    GestaoEmpresaService.FichaEmpresa identidade(@PathVariable UUID id,
            @RequestBody GestaoEmpresaService.AtualizarIdentidade req,
            @AuthenticationPrincipal Seguranca.Conta conta) {
        return service.atualizarIdentidade(id, req, conta);
    }

    @PostMapping(path = "/unidades", consumes = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    GestaoEmpresaService.FichaEmpresa criarUnidade(@PathVariable UUID id,
            @RequestBody GestaoEmpresaService.NovaUnidade req,
            @AuthenticationPrincipal Seguranca.Conta conta) {
        return service.criarUnidade(id, req, conta);
    }

    @PutMapping(path = "/unidades/{unidadeId}", consumes = "application/json")
    GestaoEmpresaService.FichaEmpresa atualizarUnidade(@PathVariable UUID id,
            @PathVariable UUID unidadeId,
            @RequestBody GestaoEmpresaService.AtualizarUnidade req,
            @AuthenticationPrincipal Seguranca.Conta conta) {
        return service.atualizarUnidade(id, unidadeId, req, conta);
    }

    @PostMapping(path = "/funcionarios", consumes = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    GestaoEmpresaService.FichaEmpresa criarFuncionario(@PathVariable UUID id,
            @RequestBody GestaoEmpresaService.NovoFuncionario req,
            @AuthenticationPrincipal Seguranca.Conta conta) {
        return service.criarFuncionario(id, req, conta);
    }

    @PutMapping(path = "/funcionarios/{vinculoId}", consumes = "application/json")
    GestaoEmpresaService.FichaEmpresa atualizarFuncionario(@PathVariable UUID id,
            @PathVariable UUID vinculoId,
            @RequestBody GestaoEmpresaService.AtualizarFuncionario req,
            @AuthenticationPrincipal Seguranca.Conta conta) {
        return service.atualizarFuncionario(id, vinculoId, req, conta);
    }

    @PutMapping(path = "/contratacao", consumes = "application/json")
    GestaoEmpresaService.FichaEmpresa contratacao(@PathVariable UUID id,
            @RequestBody GestaoEmpresaService.AtualizarContratacao req,
            @AuthenticationPrincipal Seguranca.Conta conta) {
        return service.atualizarContratacao(id, req, conta);
    }

    @PutMapping(path = "/permissoes", consumes = "application/json")
    GestaoEmpresaService.FichaEmpresa permissoes(@PathVariable UUID id,
            @RequestBody GestaoEmpresaService.AtualizarPermissoes req,
            @AuthenticationPrincipal Seguranca.Conta conta) {
        return service.atualizarPermissoes(id, req, conta);
    }

    @ExceptionHandler(GestaoEmpresaService.Falha.class)
    ResponseEntity<Map<String, String>> falha(GestaoEmpresaService.Falha e) {
        return ResponseEntity.status(e.status).body(Map.of("erro", e.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> jsonInvalido() {
        return ResponseEntity.badRequest().body(Map.of("erro", "Confira os tipos dos campos enviados."));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<Map<String, String>> idInvalido() {
        return ResponseEntity.badRequest().body(Map.of("erro", "Identificador inválido."));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<Map<String, String>> duplicado() {
        return ResponseEntity.status(409).body(Map.of("erro", "Já existe um registro com esse identificador nesta organização."));
    }
}
