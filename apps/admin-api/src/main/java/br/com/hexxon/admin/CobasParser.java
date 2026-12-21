package br.com.hexxon.admin;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Parser determinístico de impressões brutas do COBAS MIRA.
 * Espelha fielmente as regras de leitor_cobas.py e piloto/store.py (revisão e9fea59):
 * preserva valores literais, zeros à esquerda, comparadores, unidades, flags, carimbo
 * do equipamento, e separa controles (PRO IN / PRO EX) e Calibração/CQ da fila de pacientes.
 */
final class CobasParser {
    static final String PATIENT = "PATIENT RESULTS";
    static final String QUALITY = "CALIBRATION / QUALITY RESULTS";
    static final String SEPARATOR = "*".repeat(40);

    private static final Pattern COBAS_BANNER =
        Pattern.compile("\\*{4,}\\s*C\\s*O\\s*B\\s*A\\s*S\\s+M\\s*I\\s*R\\s*A\\s*\\*{4,}");
    private static final Pattern IDENTIFIERS = Pattern.compile(
        "(?<ordem>[0-9]+)\\s+PATIENT\\s*:\\s*(?<identificador>[A-Za-z0-9](?:[A-Za-z0-9 ._-]*[A-Za-z0-9])?)");
    private static final Pattern STAMP =
        Pattern.compile("[0-9]{2}:[0-9]{2}\\s*/\\s*[0-9]{2}-[A-Z]{3}-[0-9]{2}");
    private static final Pattern RESULT = Pattern.compile(
        "(?<codigo>[A-Z][A-Z0-9-]*)\\s+(?:(?<comparador><=|>=|<|>|=)\\s*)?"
        + "(?<valor>[+-]?[0-9]+(?:\\.[0-9]+)?)\\s+(?<unidade>[A-Za-z%µμ][^\\s]*)"
        + "(?:\\s+(?<flag>.+))?");

    record Resultado(String codigo, String comparador, String valor, String unidade, String flag) {}

    record Bloco(
        String tipo,          // paciente | calibracao_cq | desconhecido
        String categoria,     // paciente | controle_interno | controle_externo | calibracao_cq | desconhecido
        String estado,        // estruturado | identificado | pendente
        String motivo,        // motivo de pendência, ou ""
        String ordem,         // posição ex: "01", "13", ou ""
        String identificador, // sufixo ex: "950", "PRO IN", ou ""
        String carimboLiteral,// ex: "10:15 / 01-JAN-01", ou ""
        boolean incompleto,
        String textoOriginal,
        List<Resultado> resultados
    ) {}

    private CobasParser() {}

    static String decode(byte[] raw) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(raw)).toString();
        } catch (CharacterCodingException ex) {
            return new String(raw, Charset.forName("windows-1252"));
        }
    }

    static String classificarIdentificador(String valor) {
        if (valor == null || valor.isBlank()) return "desconhecido";
        String token = valor.toUpperCase(Locale.ROOT).replaceAll("[ ._-]+", "");
        if ("PROIN".equals(token)) return "controle_interno";
        if ("PROEX".equals(token)) return "controle_externo";
        return valor.matches("[0-9]+") ? "paciente" : "desconhecido";
    }

    private static String cleanLine(String line) {
        String s = line.replace("\u0000", "").strip();
        while (s.startsWith("\uFEFF")) s = s.substring(1).strip();
        return s;
    }

    private static boolean isCobasHeader(String label) {
        return "COBAS MIRA".equals(label) || COBAS_BANNER.matcher(label).matches();
    }

    static List<Bloco> parse(String original, boolean forcePartial) {
        if (original == null || original.isEmpty()) return List.of();
        List<Bloco> blocks = new ArrayList<>();
        StringBuilder pending = new StringBuilder();
        boolean seenHeading = false;

        List<String> rawLines = splitLinesKeepEnds(original);
        for (String line : rawLines) {
            String label = cleanLine(line);
            boolean isHeading = PATIENT.equals(label) || QUALITY.equals(label);
            boolean hasContent = hasNonEmptyLine(pending);
            if ((isCobasHeader(label) && hasContent) || (isHeading && seenHeading)) {
                blocks.add(classify(pending.toString(), false, forcePartial));
                pending.setLength(0);
                seenHeading = false;
            }
            pending.append(line);
            seenHeading |= isHeading;
            if (SEPARATOR.equals(label)) {
                blocks.add(classify(pending.toString(), true, forcePartial));
                pending.setLength(0);
                seenHeading = false;
            }
        }
        if (!blocks.isEmpty() && !hasNonEmptyLine(pending)) {
            int last = blocks.size() - 1;
            Bloco b = blocks.get(last);
            blocks.set(last, new Bloco(b.tipo(), b.categoria(), b.estado(), b.motivo(),
                b.ordem(), b.identificador(), b.carimboLiteral(), b.incompleto(),
                b.textoOriginal() + pending, b.resultados()));
        } else if (pending.length() > 0) {
            blocks.add(classify(pending.toString(), false, forcePartial));
        }
        return blocks;
    }

    private static boolean hasNonEmptyLine(StringBuilder sb) {
        if (sb.length() == 0) return false;
        for (String line : splitLinesKeepEnds(sb.toString())) {
            if (!cleanLine(line).isEmpty()) return true;
        }
        return false;
    }

    private static List<String> splitLinesKeepEnds(String text) {
        List<String> out = new ArrayList<>();
        int start = 0;
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c == '\r') {
                if (i + 1 < len && text.charAt(i + 1) == '\n') i++;
                out.add(text.substring(start, i + 1));
                start = i + 1;
            } else if (c == '\n') {
                out.add(text.substring(start, i + 1));
                start = i + 1;
            }
        }
        if (start < len) out.add(text.substring(start));
        return out;
    }

    private static Bloco classify(String raw, boolean complete, boolean forcePartial) {
        boolean isComplete = complete && !forcePartial;
        List<String> lines = new ArrayList<>();
        for (String l : splitLinesKeepEnds(raw)) {
            String c = cleanLine(l);
            if (!c.isEmpty()) lines.add(c);
        }
        List<Integer> headingIndexes = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (PATIENT.equals(line) || QUALITY.equals(line)) headingIndexes.add(i);
        }
        int contentEnd = lines.size() - (complete ? 1 : 0);
        int stampIndex = contentEnd - 1;
        String stamp = (stampIndex >= 0 && STAMP.matcher(lines.get(stampIndex)).matches())
            ? lines.get(stampIndex) : "";

        if (headingIndexes.size() != 1) {
            return new Bloco("desconhecido", "desconhecido", "pendente",
                "Cabeçalho ausente ou ambíguo", "", "", stamp, true, raw, List.of());
        }
        int index = headingIndexes.get(0);
        String heading = lines.get(index);
        if (QUALITY.equals(heading)) {
            if (!isComplete || stamp.isEmpty() || stampIndex <= index + 1) {
                return new Bloco("calibracao_cq", "calibracao_cq", "pendente",
                    "Bloco de calibração/CQ incompleto ou sem carimbo", "", "", stamp, true, raw, List.of());
            }
            return new Bloco("calibracao_cq", "calibracao_cq", "identificado",
                "", "", "", stamp, false, raw, List.of());
        }

        int bodyEnd = !stamp.isEmpty() ? stampIndex : Math.max(index + 1, contentEnd);
        List<String> body = index + 1 <= bodyEnd ? lines.subList(index + 1, bodyEnd) : List.of();
        String ordem = "";
        String identificador = "";
        boolean hasId = false;
        if (!body.isEmpty()) {
            var m = IDENTIFIERS.matcher(body.get(0));
            if (m.matches()) {
                hasId = true;
                ordem = m.group("ordem");
                identificador = m.group("identificador");
            }
        }
        List<String> resultLines = hasId ? body.subList(1, body.size()) : body;
        List<Resultado> results = new ArrayList<>();
        boolean allMatched = !resultLines.isEmpty();
        for (String rl : resultLines) {
            var rm = RESULT.matcher(rl);
            if (rm.matches()) {
                results.add(new Resultado(
                    rm.group("codigo"),
                    rm.group("comparador") == null ? "" : rm.group("comparador"),
                    rm.group("valor"),
                    rm.group("unidade"),
                    rm.group("flag") == null ? "" : rm.group("flag").strip()
                ));
            } else {
                allMatched = false;
            }
        }
        String categoria = hasId ? classificarIdentificador(identificador) : "desconhecido";
        if (!isComplete || stamp.isEmpty()) {
            return new Bloco("paciente", categoria, "pendente",
                "Impressão incompleta ou carimbo ausente", ordem, identificador, stamp, true, raw, results);
        }
        if (!hasId || !allMatched) {
            return new Bloco("paciente", categoria, "pendente",
                "Cabeçalho PATIENT ou linha de resultado fora do formato", ordem, identificador, stamp, true, raw, results);
        }
        return new Bloco("paciente", categoria, "estruturado",
            "", ordem, identificador, stamp, false, raw, results);
    }
}
