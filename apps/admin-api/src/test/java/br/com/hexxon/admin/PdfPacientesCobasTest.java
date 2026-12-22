package br.com.hexxon.admin;

import br.com.hexxon.admin.PdfPacientesCobas.Exame;
import br.com.hexxon.admin.PdfPacientesCobas.Paciente;
import com.lowagie.text.PageSize;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PdfPacientesCobasTest {
    private static final LocalDate DATA = LocalDate.of(2026,12,16);

    static String texto(byte[] arquivo) {
        try (var pdf = new PdfReader(arquivo)) {
            return new PdfTextExtractor(pdf).getTextFromPage(1);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test void folhaLimpaMantemIdentificacaoEExamesSemValores() {
        var pacientes = List.of(new Paciente("AMOSTRA 081", null, null, List.of(
            new Exame("GLIC", "Glicose", "<= 0.50", "mg/dL"),
            new Exame("GLI2", null, "92", "mg/dL"))));
        String folha = texto(PdfPacientesCobas.gerar(DATA,pacientes,true));
        for (String campo : List.of("Página 1","16/12/2026","AMOSTRA 081","IDADE","CONV:","GLICOSE:","GLI2:"))
            assertTrue(folha.contains(campo),folha);
        for (String valor : List.of("0.50","92","mg/dL","null","ANOS"))
            assertFalse(folha.contains(valor),folha);
        String resultados = texto(PdfPacientesCobas.gerar(DATA,pacientes,false));
        assertTrue(resultados.contains("GLICOSE: <= 0.50 mg/dL"),resultados);
        assertTrue(resultados.contains("GLI2: 92 mg/dL"));
    }

    @Test void preservaBlocoInteiroERepeteIdentificacaoSeExcederUmaPagina() throws IOException {
        var exames = IntStream.rangeClosed(1,110)
            .mapToObj(i -> new Exame("EX"+i,null,"1","U")).toList();
        var pacientes = List.of(new Paciente("INICIAL",null,null,exames.subList(0,60)),
            new Paciente("SEGUNDO",null,null,exames.subList(0,12)),
            new Paciente("AMOSTRA " + "A".repeat(60) + " FINAL",null,null,exames));
        try (var pdf = new PdfReader(PdfPacientesCobas.gerar(DATA,pacientes,false))) {
            assertEquals(4,pdf.getNumberOfPages());
            assertEquals(PageSize.A4.getWidth(),pdf.getPageSize(1).getWidth());
            assertEquals(PageSize.A4.getHeight(),pdf.getPageSize(1).getHeight());
            var leitor = new PdfTextExtractor(pdf);
            assertFalse(leitor.getTextFromPage(1).contains("SEGUNDO"));
            assertTrue(leitor.getTextFromPage(2).contains("SEGUNDO"));
            String a = leitor.getTextFromPage(3), b = leitor.getTextFromPage(4);
            assertTrue(a.contains("FINAL") && b.contains("FINAL") && b.contains("Página 4"));
            assertEquals(110,(a+b).lines().filter(l -> l.contains(": 1 U")).count());
        }
    }
}
