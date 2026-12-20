package br.com.hexxon.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestController
class Empresas {
    private final CadastroService service;

    Empresas(CadastroService service) {
        this.service = service;
    }

    @PostMapping(path="/api/empresas", consumes="application/json")
    ResponseEntity<ConsultaLocal.Empresa> cadastrar(@RequestBody Cadastro pedido,
            @AuthenticationPrincipal Seguranca.Conta conta) throws JsonProcessingException {
        var r=service.cadastrar(pedido,conta);
        return ResponseEntity.status(r.criada() ? 201 : 200).body(r.empresa());
    }

    record Erro(String erro) {}

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Erro> invalido(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(new Erro(e.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Erro> jsonInvalido() {
        return ResponseEntity.badRequest().body(new Erro("Confira os tipos dos campos e o identificador do pedido."));
    }

    @ExceptionHandler(CadastroService.PedidoDivergente.class)
    ResponseEntity<Erro> divergente() {
        return ResponseEntity.status(409).body(new Erro("Este pedido já foi usado com outros dados."));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<Erro> duplicado() {
        return ResponseEntity.status(409).body(new Erro("Este endereço interno já está em uso."));
    }
}
