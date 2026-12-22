package br.com.hexxon.admin;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.lowagie.text.Document;
import com.lowagie.text.PageSize;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Folha de bancada A4. Coordenadas em pontos, medidas a partir do alto da folha. */
final class PdfPacientesCobas {
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Paciente(String identificador, String idade, String convenio, List<Exame> exames) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Exame(String exame, String nome, String valor, String unidade) {}

    private static final float ESQUERDA = 28, DIREITA = 574, TOPO = 72, FIM = 810;
    private static final float PASSO = 10f, CABECALHO = 12, CORPO = 9.25f;
    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final PdfContentByte papel;
    private final BaseFont normal, negrito;
    private final Document doc;
    private float y;
    private int pagina;

    private PdfPacientesCobas(Document doc, PdfWriter writer) throws IOException {
        this.doc = doc;
        papel = writer.getDirectContent();
        normal = BaseFont.createFont(BaseFont.COURIER, BaseFont.WINANSI, false);
        negrito = BaseFont.createFont(BaseFont.COURIER_BOLD, BaseFont.WINANSI, false);
    }

    static byte[] gerar(LocalDate data, List<Paciente> pacientes, boolean semResultados) {
        var out = new ByteArrayOutputStream();
        try (var doc = new Document(PageSize.A4)) {
            var writer = PdfWriter.getInstance(doc, out);
            doc.open();
            var folha = new PdfPacientesCobas(doc, writer);
            folha.novaPagina();
            if (pacientes.isEmpty()) {
                folha.texto(folha.normal, CORPO, ESQUERDA, TOPO + PASSO, "Nenhum resultado de paciente neste lote.");
            }
            for (var paciente : pacientes) folha.bloco(data.format(DATA), paciente, semResultados);
        } catch (IOException e) {
            throw new IllegalStateException("Falha ao gerar PDF de pacientes.", e);
        }
        return out.toByteArray();
    }

    private void novaPagina() {
        if (pagina > 0) doc.newPage();
        y = TOPO;
        String numero = "Página " + (++pagina);
        texto(normal, 11, DIREITA - normal.getWidthPoint(numero, 11), y - 3, numero);
        papel.setLineWidth(0.35f);
        papel.setGrayStroke(0.35f);
        papel.moveTo(ESQUERDA, PageSize.A4.getHeight() - y);
        papel.lineTo(DIREITA, PageSize.A4.getHeight() - y);
        papel.stroke();
    }

    private void bloco(String data, Paciente paciente, boolean semResultados) {
        var ids = quebrar(paciente.identificador(), 49);
        var linhas = new ArrayList<List<String>>();
        for (var exame : paciente.exames()) {
            String nome = exame.nome() == null || exame.nome().isBlank() ? exame.exame() : exame.nome();
            String resultado = semResultados ? "" : " " + exame.valor() + " " + Objects.toString(exame.unidade(), "");
            linhas.add(quebrar(nome.toUpperCase(Locale.ROOT) + ":" + resultado.stripTrailing(), 97));
        }
        float altura = (1 + ids.size()) * CABECALHO + 3;
        float total = altura + linhas.stream().mapToInt(List::size).sum() * PASSO;
        // Mantém o paciente inteiro quando cabe numa folha. Repete a identificação em listas extensas.
        if (y > TOPO && y + total > FIM) novaPagina();
        int i = 0;
        do {
            if (i < linhas.size() && altura + linhas.get(i).size() * PASSO > FIM - TOPO) {
                throw new IllegalArgumentException("Identificação ou exame excede uma folha.");
            }
            float inicio = y;
            texto(negrito, 13, ESQUERDA + 15, y + 11, data);
            texto(negrito, 11.5f, 418, y + 11, "IDADE");
            texto(negrito, 11.5f, 418, y + 23, "CONV:");
            if (paciente.idade() != null && !paciente.idade().isBlank()) {
                texto(negrito, 11.5f, 471, y + 11, paciente.idade() + " ANOS");
            }
            texto(negrito, 11.5f, 471, y + 23, Objects.toString(paciente.convenio(), ""));
            for (int n = 0; n < ids.size(); n++) {
                texto(negrito, 12.75f, ESQUERDA + 9, y + 23 + n * CABECALHO, ids.get(n));
            }
            y += altura;
            while (i < linhas.size() && y + linhas.get(i).size() * PASSO <= FIM) {
                for (String linha : linhas.get(i++)) {
                    texto(normal, CORPO, ESQUERDA + 1, y + PASSO - 3, linha);
                    y += PASSO;
                }
            }
            papel.moveTo(ESQUERDA, PageSize.A4.getHeight() - inicio);
            papel.lineTo(ESQUERDA, PageSize.A4.getHeight() - y);
            papel.lineTo(DIREITA, PageSize.A4.getHeight() - y);
            papel.lineTo(DIREITA, PageSize.A4.getHeight() - inicio);
            papel.stroke();
            if (i < linhas.size()) novaPagina();
        } while (i < linhas.size());
    }

    private static List<String> quebrar(String texto, int limite) {
        var linhas = new ArrayList<String>();
        String resto = texto.strip().replaceAll("[\\r\\n\\t]", " ");
        while (resto.length() > limite) {
            int corte = resto.lastIndexOf(' ', limite);
            if (corte <= 0) corte = limite;
            linhas.add(resto.substring(0, corte));
            resto = resto.substring(corte).stripLeading();
        }
        linhas.add(resto);
        return linhas;
    }

    private void texto(BaseFont fonte, float tamanho, float x, float topo, String s) {
        papel.saveState();
        if (fonte == negrito) {
            papel.setGrayStroke(0);
            papel.setLineWidth(0.28f);
        }
        papel.beginText();
        if (fonte == negrito) papel.setTextRenderingMode(PdfContentByte.TEXT_RENDER_MODE_FILL_STROKE);
        papel.setFontAndSize(fonte, tamanho);
        papel.setTextMatrix(x, PageSize.A4.getHeight() - topo);
        papel.showText(s);
        papel.endText();
        papel.restoreState();
    }
}
