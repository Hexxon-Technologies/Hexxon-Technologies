package br.com.hexxon.admin;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TriagemTest {
    @Test void minimoZeroERejeicao() {
        assertNull(Triagem.detectar(new double[]{-2,-1,0,1,2}));
        assertNull(Triagem.detectar(new double[]{.1,.1,.1,0,.1,.1,.1}));
        assertNull(Triagem.detectar(new double[]{.1,.1,.1,.1,.1,.1,.1,.1,.1,.1}));
        assertNull(Triagem.detectar(new double[]{-2,2,-2,2,-2,2}));
        assertNull(Triagem.detectar(new double[]{1,1,1,1,1,Double.NaN}));
    }
    @Test void sequenciasEInclinacao() {
        var curta=Triagem.detectar(new double[]{.1,.1,.1,.1,.1,.1});
        assertEquals(6,curta.sequencia());
        assertEquals("Média",curta.prioridade());
        var longa=Triagem.detectar(new double[]{-.1,-.1,-.1,-.1,-.1,-.1,-.1,-.1});
        assertEquals("Deslocamento",longa.nome());
        assertEquals("Alta",longa.prioridade());
        var subida=Triagem.detectar(new double[]{-1.5,-1,-.5,0,.5,1,1.5});
        assertEquals("Deriva ascendente",subida.nome());
        assertEquals("Alta",subida.prioridade());
        assertEquals(.5,subida.ajuste().inclinacao());
        assertEquals(1,subida.ajuste().r2());
        assertEquals("Deriva descendente",Triagem.detectar(new double[]{1,.6,.2,-.2,-.6,-1}).nome());
    }
}
