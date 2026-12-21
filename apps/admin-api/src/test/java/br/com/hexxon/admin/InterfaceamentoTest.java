package br.com.hexxon.admin;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class InterfaceamentoTest {
    @Test
    void interpretaBlocosCompletosControlesEIncompletos() {
        String txt = """
            COBAS MIRA
            LABORATORIO FICTICIO
            PATIENT RESULTS
            01 PATIENT: 007
                 GLIC       12.340 mg/dl   >NORM RANGE
                 TGP           22 U/l
                 TGP         > 24 U/l     >SAMP LIMIT
                                10:15 / 01-JAN-01
            ****************************************
            COBAS MIRA
            LABORATORIO FICTICIO
            CALIBRATION / QUALITY RESULTS
                 BLANK
                 CAL-1
                                10:18 / 01-JAN-01
            ****************************************
            COBAS MIRA
            BLOCO EXPERIMENTAL DESCONHECIDO
                                10:20 / 01-JAN-01
            ****************************************
            COBAS MIRA
            LABORATORIO FICTICIO
            PATIENT RESULTS
            02 PATIENT: 950
                 GLIC          15 mg/dl
            """;

        List<CobasParser.Bloco> blocos = CobasParser.parse(txt, false);
        assertEquals(4, blocos.size());

        var b0 = blocos.get(0);
        assertEquals("paciente", b0.categoria());
        assertEquals("estruturado", b0.estado());
        assertFalse(b0.incompleto());
        assertEquals("01", b0.ordem());
        assertEquals("007", b0.identificador());
        assertEquals("10:15 / 01-JAN-01", b0.carimboLiteral());
        assertEquals(3, b0.resultados().size());
        assertEquals("12.340", b0.resultados().get(0).valor());
        assertEquals(">NORM RANGE", b0.resultados().get(0).flag());
        assertEquals(">", b0.resultados().get(2).comparador());
        assertEquals("24", b0.resultados().get(2).valor());
        assertEquals(">SAMP LIMIT", b0.resultados().get(2).flag());

        var b1 = blocos.get(1);
        assertEquals("calibracao_cq", b1.categoria());
        assertEquals("identificado", b1.estado());
        assertFalse(b1.incompleto());

        var b2 = blocos.get(2);
        assertEquals("desconhecido", b2.categoria());
        assertEquals("pendente", b2.estado());
        assertTrue(b2.incompleto());

        var b3 = blocos.get(3);
        assertEquals("paciente", b3.categoria());
        assertEquals("pendente", b3.estado());
        assertTrue(b3.incompleto());
        assertEquals("02", b3.ordem());
        assertEquals("950", b3.identificador());
    }

    @Test
    void separaControlesProInProExERepeticoesGli2Col2() {
        String txt = """
            ********  C O B A S   M I R A   ********
            LABORATORIO FICTICIO
            PATIENT RESULTS
            01 PATIENT: PRO IN
                 GLIC       91.2 mg/dl
                                10:15 / 01-JAN-01
            ****************************************
            ********  C O B A S   M I R A   ********
            LABORATORIO FICTICIO
            PATIENT RESULTS
            02 PATIENT: PRO EX
                 GLIC       99.0 mg/dl
                                10:16 / 01-JAN-01
            ****************************************
            ********  C O B A S   M I R A   ********
            LABORATORIO FICTICIO
            PATIENT RESULTS
            13 PATIENT: 655
                 GLIC        224 mg/dl   >NORM RANGE
                 GLI2        245 mg/dl   >NORM RANGE
                 COL         198 mg/dl
                 COL2        212 mg/dl
                                10:22 / 01-JAN-01
            ****************************************
            """;

        var blocos = CobasParser.parse(txt, false);
        assertEquals(3, blocos.size());
        assertEquals("controle_interno", blocos.get(0).categoria());
        assertEquals("controle_externo", blocos.get(1).categoria());
        assertEquals("paciente", blocos.get(2).categoria());
        assertEquals(4, blocos.get(2).resultados().size());
        assertEquals("GLI2", blocos.get(2).resultados().get(1).codigo());
        assertEquals("COL2", blocos.get(2).resultados().get(3).codigo());
    }

    @Test
    void marcaParcialMesmoComSeparadorQuandoSinalizadoPelaSerial() {
        String txt = """
            COBAS MIRA
            PATIENT RESULTS
            03 PATIENT: 002
                 GLIC          91 mg/dl
                                10:15 / 01-JAN-01
            ****************************************
            """;
        var blocos = CobasParser.parse(txt, true);
        assertEquals(1, blocos.size());
        assertTrue(blocos.get(0).incompleto());
        assertEquals("pendente", blocos.get(0).estado());
    }
}
