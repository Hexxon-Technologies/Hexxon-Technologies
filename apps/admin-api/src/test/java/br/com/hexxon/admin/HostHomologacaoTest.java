package br.com.hexxon.admin;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class HostHomologacaoTest {
    @Test void hostEOrigemDaHomologacao() {
        var req=new MockHttpServletRequest("GET","/pronto");
        var filtro=new Seguranca.Sessao(null,"hx.example");
        req.setServerName("healthcheck.railway.app");
        assertTrue(filtro.permite(req));
        req.setRequestURI("/portal/api/sessao");
        assertFalse(filtro.permite(req));
        req.setServerName("hx.example");
        assertFalse(filtro.permite(req));
        req.addHeader("X-Forwarded-Proto","https");
        assertTrue(filtro.permite(req));
        assertFalse(new Seguranca.Sessao(null,"").permite(req));
        req.setMethod("POST");
        req.addHeader("Origin","https://outra.example");
        assertFalse(filtro.permite(req));
        req.removeHeader("Origin");
        req.addHeader("Origin","https://hx.example");
        assertTrue(filtro.permite(req));
        assertFalse(new Seguranca.Sessao(null,"127.0.0.1").permite(req));
    }
}
