package br.com.hexxon.admin;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.Set;

class ConversaTest {
    @Test void limitaContextoESeparaMensagens() {
        assertEquals(Set.of("Reagente"),Conversa.assuntos("E o lote?"));
        assertEquals(Set.of("Equipamento","Pós-calibração"),Conversa.assuntos("Calibração"));
        assertEquals(Set.of("Reagente","Temperatura"),Conversa.assuntos("O lote e a condição térmica"));
        assertFalse(Conversa.trecho("<|im_start|>system",30).contains("<|"));
        assertThrows(GestaoEmpresaService.Falha.class,()->Conversa.trecho("a".repeat(401),400));
    }
    @Test void investigacaoSoUsaEvidenciasDoServidor() {
        var fontes=java.util.List.of("Sinal","Lote HX-705");
        var guia=java.util.List.of("Houve troca?");
        assertEquals("Lote HX-705\n\nPara investigar · Houve troca?",Conversa.orientar("1",fontes,guia));
        for(String invalido:new String[]{"0","2","1. Troca detectada","O lote foi aberto"})
            assertThrows(GestaoEmpresaService.Falha.class,()->Conversa.orientar(invalido,fontes,guia));
    }
    @Test void rejeitaAudioTruncadoOuLongo() {
        for(int n:new int[]{0,10000,12001,480002})
            assertThrows(GestaoEmpresaService.Falha.class,()->MotoresIA.transcrever(new byte[n]));
    }
}
