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

    @Test
    void impressaoSeparaPosicaoDoIdentificadorSemHerdarControle() {
        var itens = CobasMiraParser.parse("""
            PATIENT RESULTS
            01 PATIENT: PRO IN
            GLIC 91.2 mg/dl
            02 PATIENT: PRO EX
            GLIC 99.0 mg/dl
            ****************************************
            PATIENT RESULTS
            13 PATIENT: 00655
            GLIC 224 mg/dl >NORM RANGE
            GLI2 245 mg/dl
            03 PATIENT: 007
            COL 198 mg/dl
            10 PATIENT: 007
            COL 212 mg/dl
            11 PATIENT: 950
            TGP 22 U/l
            """).itens();
        assertEquals(java.util.List.of("PRO IN", "00655", "00655", "007", "007", "950"),
            itens.stream().map(CobasMiraParser.Item::identificador).toList());
        assertEquals("CQ", itens.get(0).tipo());
        assertTrue(itens.stream().skip(1).allMatch(i -> i.tipo().equals("PACIENTE")));
        assertEquals(">NORM RANGE", itens.get(1).bandeira());
    }

    @Test
    void naoAtribuiResultadoSemIdentificacaoAoBlocoAnterior() {
        var itens = CobasMiraParser.parse("""
            01 PATIENT: PRO IN
            GLIC 92 mg/dl
            PATIENT RESULTS
            GLIC 199 mg/dl
            15 PATIENT: 005
            GLIC 123 mg/dl
            16 PATIENT:
            TGP 100 U/l
            17 PATIENT: PRO EX
            COL 100 mg/dl
            18 PATIENT: 006
            GLIC 90 mg/dl E04
            CALIBRATION / QUALITY RESULTS
            COL 131 mg/dl
            """).itens();
        assertEquals(java.util.List.of("92", "123"),
            itens.stream().map(CobasMiraParser.Item::valorTexto).toList());
    }

    @Test
    void preservaComparadorDePacienteSemConverterLimiteEmMedicaoDeControle() {
        var itens = CobasMiraParser.parse("""
            01 PATIENT: PRO IN
            TGP > 24 U/l
            13 PATIENT: 007
            TGP > 24 U/l >SAMP LIMIT
            GLIC <=0,50 mg/dl
            COL < 15 mg/dl E04
            """).itens();
        assertEquals(java.util.List.of("> 24", "<= 0.50"),
            itens.stream().map(CobasMiraParser.Item::valorTexto).toList());
        assertEquals(">SAMP LIMIT", itens.get(0).bandeira());
        assertEquals("U/l", itens.get(0).unidade());
    }
}
