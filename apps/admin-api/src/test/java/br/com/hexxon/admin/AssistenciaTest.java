package br.com.hexxon.admin;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import br.com.hexxon.admin.LeitorVisor.Candidato;
import java.util.List;

class AssistenciaTest {
    @Test void interpretaRotulosSemInferirSensorPorPosicao() {
        var itens=LeitorVisor.interpretar("20/12/2026\nIN 21.3 C\nOUT − 14,5 C\n09:05 67% RH\n3.1\nOUT 90 F\nIN 40F","min");
        assertEquals(List.of(new Candidato("tempMinIn","21.3"),new Candidato("tempMin","-14.5"),
            new Candidato("hora","09:05"),new Candidato("umidade","67"),new Candidato("","3.1")),itens);
        assertTrue(LeitorVisor.interpretar("99:88\n101% RH\nSem números","max").isEmpty());
        assertEquals("tempMin",LeitorVisor.interpretar("MIN OUT 0.0","max").getFirst().campo());
        assertTrue(LeitorVisor.interpretar("OUT 2.0\nOUT 4.0","max").stream().allMatch(x->x.campo().isEmpty()));
    }
    @Test void omiteDivergenciaEntreEscalasInclusiveSinalESensor() {
        var leitura=LeitorVisor.comparar(LeitorVisor.interpretar("MAX OUT 6.4 C\n90% RH\nIN 20 C","max"),
            LeitorVisor.interpretar("MAX OUT 6.4 C\n50% RH\nIN -20 C","max"));
        assertTrue(leitura.divergencia());
        assertEquals(List.of(new Candidato("tempMax","6.4")),leitura.sugestoes());
        assertTrue(LeitorVisor.comparar(List.of(new Candidato("tempMax","6.4")),
            List.of(new Candidato("tempMaxIn","6.4"))).sugestoes().isEmpty());
    }
    @Test void tendenciaNaoExtrapolaQuandoFaltamAmostras() {
        assertNull(Assistencia.ajustar(new double[]{1,2,3,4}));
        var ajuste=Assistencia.ajustar(new double[]{10,9,8,7,6});
        assertEquals(-1,ajuste.inclinacao(),1e-10);
        assertEquals(1,ajuste.r2(),1e-10);
        assertEquals(0,Assistencia.ajustar(new double[]{2,2,2,2,2}).inclinacao());
    }
}
