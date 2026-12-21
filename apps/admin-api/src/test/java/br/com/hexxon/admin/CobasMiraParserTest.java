package br.com.hexxon.admin;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CobasMiraParserTest {

    @Test
    void separaProInEPacientesEIgnoraProExEErros() {
        String txt = """
            00 COBAS MIRA 2026-12-21
            01 PRO IN N1
            10 GLU 98.4 mg/dL
            10 GLU 99.1 mg/dL
            10 COL 182.0 mg/dL
            01 PRO EX PNCQ-01
            10 GLU 110.0 mg/dL
            10 COL 200.0 mg/dL
            01 PAC 1042 - MARIA SILVA
            10 GLU 92.0 mg/dL
            10 URE 34.5 mg/dL
            10 CRE *** ERR
            10 TGO 28.0 U/L E04
            10 TGP 31.0 U/L
            01 PAC 1043 - JOAO SOUZA
            10 COL 214.0 mg/dL
            10 COL 218.5 mg/dL
            """;

        var res = CobasMiraParser.parse(txt);

        // PRO EX (2 linhas) e ERROS (CRE *** ERR e TGO E04) nunca podem aparecer
        assertTrue(res.ignoradosProEx() >= 1);
        assertTrue(res.ignoradosErro() >= 2);
        assertEquals(8, res.itens().size());

        long qtdCq = res.itens().stream().filter(i -> "CQ".equals(i.tipo())).count();
        long qtdPac = res.itens().stream().filter(i -> "PACIENTE".equals(i.tipo())).count();
        assertEquals(3, qtdCq);
        assertEquals(5, qtdPac);

        assertTrue(res.itens().stream().noneMatch(i -> i.identificador().toUpperCase().contains("PRO EX")));
        assertTrue(res.itens().stream().noneMatch(i -> "CRE".equals(i.exame()) || "TGO".equals(i.exame())));
        assertEquals(new BigDecimal("98.4"), res.itens().get(0).valor());
    }

    @Test
    void aceitaFormatoTabularComVirgulaDecimal() {
        String txt = """
            AMOSTRA|EXAME|VALOR|UNIDADE|FLAG
            PRO IN N2|GLU|245,6|mg/dL|
            PRO EX 02|GLU|120,0|mg/dL|
            1050|COL|175,2|mg/dL|
            1050|TGL|NO SAMPLE|mg/dL|ERR
            """;

        var res = CobasMiraParser.parse(txt);

        assertEquals(2, res.itens().size());
        assertEquals("CQ", res.itens().get(0).tipo());
        assertEquals("PRO IN N2", res.itens().get(0).identificador());
        assertEquals(new BigDecimal("245.6"), res.itens().get(0).valor());
        assertEquals("PACIENTE", res.itens().get(1).tipo());
        assertEquals("1050", res.itens().get(1).identificador());
        assertEquals(1, res.ignoradosProEx());
        assertEquals(1, res.ignoradosErro());
    }
}
