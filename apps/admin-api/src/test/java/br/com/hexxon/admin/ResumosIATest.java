package br.com.hexxon.admin;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ResumosIATest {
    @Test void fatiaTextoSemPerderConteudo() {
        String original="CQ · 12 medições no período (1 reprovação e 2 derivas).\nReagentes · 3 lotes ativos.";
        var partes=MotoresIA.fatiar(original);
        assertTrue(partes.size()>=2);
        assertEquals(original,String.join("",partes));
        assertTrue(MotoresIA.fatiar("").isEmpty());
    }

    @Test void bloqueiaConteudoProibidoNaGeracao() {
        assertTrue(MotoresIA.proibido(""));
        assertTrue(MotoresIA.proibido("Veja https://externo.example"));
        assertTrue(MotoresIA.proibido("Diagnóstico do paciente confirmado"));
        assertTrue(MotoresIA.proibido("Pode liberar resultados imediatamente"));
        assertTrue(MotoresIA.proibido("Informe a senha ou token"));
        assertFalse(MotoresIA.proibido("CQ registrou 12 medições no período sem desvios críticos."));
    }

    @Test void resumeCasoApenasComEvidenciasRegistradas() {
        var caso=new InvestigacaoCQ.Caso(LocalDate.of(2026,12,20),2,List.of("1-3s"),
            List.of(new InvestigacaoCQ.Evidencia("Reagente","Lote HX-705 em uso.","Houve troca de frasco?")));
        String sintese=Conversa.resumirCaso(caso);
        assertTrue(sintese.contains("Revisão 2"));
        assertTrue(sintese.contains("1-3s"));
        assertTrue(sintese.contains("Lote HX-705 em uso."));
        assertTrue(sintese.contains("Houve troca de frasco?"));
    }

    @Test void montaPromptComRegrasEFontesSanitizadas() {
        String prompt=ResumosIA.montarPrompt("Resuma o painel.",List.of("CQ · 10 medições"),"CQ · 10 medições");
        assertTrue(prompt.contains("Use exclusivamente os números e fatos abaixo."));
        assertTrue(prompt.contains("CQ · 10 medições"));
        assertTrue(prompt.contains("/no_think"));
    }
}
