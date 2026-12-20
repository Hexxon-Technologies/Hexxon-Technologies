package br.com.hexxon.admin;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class Acessos {
    private final Equipe equipe;
    private final String ambiente;

    Acessos(Equipe equipe,@Value("${HX_ENV}") String ambiente) {
        this.equipe=equipe;
        this.ambiente=ambiente;
    }

    record Identidade(UUID id,String nome,String email,String perfil) {}
    record Sessao(String ambiente,boolean ficticio,boolean primeiroAcesso,String csrf,Identidade conta) {}
    record Inicio(String codigo,String nome,String email,String senha) {}
    record Novo(String nome,String email,Equipe.Perfil perfil) {}
    record Mudanca(long versao,Equipe.Perfil perfil,Boolean ativo) {}
    record Revisao(long versao) {}
    record Troca(String atual,String nova) {}

    @GetMapping("/sessao")
    Sessao sessao(@AuthenticationPrincipal Seguranca.Conta c,CsrfToken csrf) {
        return new Sessao(ambiente,true,equipe.primeiraConta(),csrf.getToken(),
            c==null ? null : new Identidade(c.id,c.nome,c.getUsername(),c.perfil));
    }

    @PostMapping("/iniciar")
    @ResponseStatus(HttpStatus.CREATED)
    void iniciar(@RequestBody Inicio i) { equipe.iniciar(i.codigo(),i.nome(),i.email(),i.senha()); }

    @GetMapping("/usuarios")
    List<Equipe.Usuario> listar() { return equipe.listar(); }

    @GetMapping("/historico")
    List<Equipe.Evento> eventos() { return equipe.historico(); }

    @PostMapping("/usuarios")
    @ResponseStatus(HttpStatus.CREATED)
    Equipe.Credencial criar(@AuthenticationPrincipal Seguranca.Conta c,@RequestBody Novo n) {
        return equipe.adicionar(c,n.nome(),n.email(),n.perfil());
    }

    @PutMapping("/usuarios/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void alterar(@AuthenticationPrincipal Seguranca.Conta c,@PathVariable UUID id,@RequestBody Mudanca m) {
        equipe.alterar(c,id,m.versao(),m.perfil(),m.ativo());
    }

    @PostMapping("/usuarios/{id}/redefinir")
    Equipe.Credencial redefinir(@AuthenticationPrincipal Seguranca.Conta c,
                                @PathVariable UUID id,@RequestBody Revisao r) {
        return equipe.redefinir(c,id,r.versao());
    }

    @PostMapping("/senha")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void trocar(@AuthenticationPrincipal Seguranca.Conta c,@RequestBody Troca t,HttpServletRequest req) {
        equipe.trocar(c,t.atual(),t.nova());
        req.getSession().invalidate();
    }

    @ExceptionHandler(Equipe.Falha.class)
    ResponseEntity<Map<String,String>> falha(Equipe.Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));
    }
}
