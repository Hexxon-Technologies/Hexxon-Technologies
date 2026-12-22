package br.com.hexxon.admin;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parser para saída TXT / serial (RS-232 / Host Interface / ASTM) do analisador COBAS MIRA.
 * Regras operacionais obrigatórias:
 * - Separa rigorosamente PRO IN (Controle de Qualidade -> tipo "CQ") e resultados de pacientes ("PACIENTE").
 * - PRO EX (controle externo) e blocos/linhas de ERRO nunca são emitidos como resultados.
 */
final class CobasMiraParser {
    private CobasMiraParser() {}

    record Item(String tipo, String identificador, String exame, BigDecimal valor, String valorTexto,
                String unidade, String bandeira, int bloco, boolean intermediario,String posicao) {}

    record Resultado(List<Item> itens, int totalBlocos, int ignoradosProEx, int ignoradosErro) {}

    private static final Pattern PRO_EX = Pattern.compile(
        "(?i)(^|[\\s|;:/_-])(PRO[\\s_-]*EX|CONTROLE[\\s_-]*EXTERNO|CTRL[\\s_-]*EX|CQ[\\s_-]*EX|PNCQ)($|[\\s|;:/_-])");
    private static final Pattern PRO_IN = Pattern.compile(
        "(?i)(^|[\\s|;:/_-])(PRO[\\s_-]*IN|CONTROLE[\\s_-]*INTERNO|CTRL[\\s_-]*IN|CQ[\\s_-]*IN|CTRL|CONTROL|CONTROLE|QC)($|[\\s|;:/_-])");
    private static final Pattern LINHA_ERRO = Pattern.compile(
        "(?i)(^|[\\s|;:/])(ERR|ERRO|ERROR|ABORT|NO\\s+SAMPLE|NO\\s+REAG|REAGENT\\s+ERR|AIR\\s+DET|CLOT|LAMP\\s+ERR|TEMP\\s+ERR|OVERFLOW|UNDERFLOW|INVALID|FALHA|\\*{3,}|-{3,}|E\\d{2})($|[\\s|;:/])");
    private static final Pattern BANDEIRA_ERRO = Pattern.compile(
        "(?i)^(E\\d*|ERR|ERROR|ERRO|ABORT|X|\\*+|FLAG\\s*E|NO\\s*SAMPLE|NO\\s*REAG)$");
    private static final Pattern CABECALHO_AMOSTRA = Pattern.compile(
        "(?i)^(?:SAMPLE|AMOSTRA|PACIENTE|PATIENT|ID|IDENTIFICACAO|IDENTIFICAÇÃO|CUP|TUBO)\\s*[:=#-]\\s*(.+)$");
    private static final Pattern PACIENTE_IMPRESSAO = Pattern.compile(
        "(?i)^(?:\\d+\\s+)?PATIENT\\s*(?:[:=#-]\\s*([^|;]*))?$");
    private static final Pattern COBAS_BLOCO_AMOSTRA = Pattern.compile(
        "^0[12]\\s+(.+)$");
    private static final Pattern COBAS_BLOCO_RESULTADO = Pattern.compile(
        "^(?:10|11|03)\\s+([A-Za-z0-9_./+-]{1,40})\\s+([-+]?\\d+(?:[.,]\\d+)?)(?:\\s+([A-Za-z%/^0-9µuLdm.-]{1,24}))?(?:\\s+(.+))?$");
    private static final Pattern RESULTADO_SIMPLES = Pattern.compile(
        "^([A-Za-z][A-Za-z0-9_./+-]{0,39})\\s+(?:(?<comparador>[<>]=?|=)\\s*)?([-+]?\\d+(?:[.,]\\d+)?)(?:\\s+([A-Za-z%/^0-9µuLdm.-]{1,24}))?(?:\\s+(.+))?$");
    private static final Pattern NUMERO = Pattern.compile("^[-+]?\\d+(?:[.,]\\d+)?$");

    static Resultado parse(String bruto) {
        if (bruto == null || bruto.isBlank()) {
            return new Resultado(List.of(), 0, 0, 0);
        }
        String limpo = bruto
            .replace("\u0001", "\n")
            .replace("\u0002", "\n")
            .replace("\u0003", "\n")
            .replace("\u0004", "\n")
            .replace("\u0006", "")
            .replace("\u0015", "")
            .replace("\r\n", "\n")
            .replace("\r", "\n");

        var itens = new ArrayList<Item>();
        int blocos = 0;
        boolean parcial=false;
        String posicao=null;
        int proEx = 0;
        int erros = 0;

        String amostraAtual = null;
        boolean ignorarAmostraProEx = false;
        boolean ignorarAmostraErro = false;

        for (String rawLine : limpo.split("\n")) {
            String linha = rawLine.replace("\u0000", "").replace("\uFEFF", "").strip();
            if (linha.isEmpty()) continue;
            if (linha.equalsIgnoreCase("INTERIM REPORT")) { parcial=true; continue; }
            if (linha.startsWith("****") || linha.equalsIgnoreCase(CobasParser.PATIENT)) parcial=false;
            // A posição da impressão (inclusive 03, 10 e 11) não é um código de resultado.
            // Cada novo bloco exige identificação própria, mesmo que chegue incompleto.
            if (linha.equalsIgnoreCase(CobasParser.PATIENT) || linha.equalsIgnoreCase(CobasParser.QUALITY)
                    || linha.startsWith("****") || linha.equalsIgnoreCase("COBAS MIRA")) {
                amostraAtual = null;
                posicao=null;
                ignorarAmostraProEx = false;
                ignorarAmostraErro = false;
                continue;
            }
            Matcher paciente = PACIENTE_IMPRESSAO.matcher(linha);
            if (paciente.matches()) {
                posicao=Character.isDigit(linha.charAt(0))?linha.split("\\s+",2)[0]:null;
                blocos++;
                String id = paciente.group(1) == null ? "" : paciente.group(1).strip().replaceAll("\\s+", " ");
                ignorarAmostraProEx = ehProEx(id);
                ignorarAmostraErro = !ignorarAmostraProEx && (id.isEmpty() || id.length() > 80 || ehErroTexto(id));
                amostraAtual = ignorarAmostraProEx || ignorarAmostraErro ? null : id;
                if (ignorarAmostraProEx) proEx++;
                else if (ignorarAmostraErro) erros++;
                continue;
            }
            if (linha.startsWith("00 ") || linha.equals("00") || linha.startsWith("H|") || linha.startsWith("L|")
                    || linha.startsWith("===") || linha.startsWith("--- COBAS") || linha.startsWith("#")) {
                continue;
            }

            // ASTM Patient / Order header: P|1|... or O|1|<sample_id>|...
            if (linha.startsWith("P|") || linha.startsWith("O|")) {
                String[] p = linha.split("\\|", -1);
                String id = linha.startsWith("O|") && p.length > 2 && !p[2].isBlank()
                    ? p[2].strip()
                    : (p.length > 3 && !p[3].isBlank() ? p[3].strip() : (p.length > 2 ? p[2].strip() : ""));
                if (!id.isBlank()) {
                    blocos++;
                    amostraAtual = limparIdentificador(id);
                    ignorarAmostraProEx = ehProEx(amostraAtual);
                    ignorarAmostraErro = !ignorarAmostraProEx && ehErroTexto(linha);
                    if (ignorarAmostraProEx) proEx++;
                    else if (ignorarAmostraErro) erros++;
                }
                continue;
            }

            // ASTM Result line: R|1|^^^GLU|98.4|mg/dL||N||F
            if (linha.startsWith("R|")) {
                if (ignorarAmostraProEx) { proEx++; continue; }
                if (ignorarAmostraErro) { erros++; continue; }
                String[] p = linha.split("\\|", -1);
                if (p.length < 4) { erros++; continue; }
                String exame = extrairExameAstm(p[2]);
                String valStr = p[3].strip();
                String unidade = p.length > 4 ? p[4].strip() : "";
                String flag = p.length > 6 ? p[6].strip() : "";
                if (amostraAtual == null || amostraAtual.isBlank() || exame.isBlank()
                        || ehErroValorOuFlag(valStr, flag) || ehErroTexto(linha)) {
                    erros++;
                    continue;
                }
                adicionar(itens, blocos, parcial, posicao, amostraAtual, exame, valStr, unidade, flag);
                continue;
            }

            // Linhas delimitadas por | ou ; ou tab (formato tabular / exportado)
            if (linha.contains("|") || linha.contains(";") || linha.contains("\t")) {
                String sep = linha.contains("|") ? "\\|" : (linha.contains(";") ? ";" : "\t");
                String[] cols = linha.split(sep, -1);
                if (cols.length >= 3) {
                    String col0 = cols[0].strip();
                    String col1 = cols[1].strip();
                    String col2 = cols[2].strip();
                    String col3 = cols.length > 3 ? cols[3].strip() : "";
                    String col4 = cols.length > 4 ? cols[4].strip() : "";
                    // Ignora cabeçalho tabular
                    if (col0.equalsIgnoreCase("AMOSTRA") || col0.equalsIgnoreCase("PACIENTE")
                            || col0.equalsIgnoreCase("ID") || col1.equalsIgnoreCase("EXAME")) {
                        continue;
                    }
                    blocos++;
                    if (ehProEx(col0) || ehProEx(linha)) {
                        proEx++;
                        continue;
                    }
                    if (ehErroTexto(linha) || ehErroValorOuFlag(col2, col4)) {
                        erros++;
                        continue;
                    }
                    String id = limparIdentificador(col0);
                    String exame = limparExame(col1);
                    if (id.isBlank() || exame.isBlank()) {
                        erros++;
                        continue;
                    }
                    adicionar(itens, 0, false, null,id, exame, col2, col3, col4);
                    continue;
                }
            }

            // Cabeçalho explícito de amostra (SAMPLE:, AMOSTRA:, PACIENTE:, ID:)
            Matcher mCab = CABECALHO_AMOSTRA.matcher(linha);
            if (mCab.matches()) {
                blocos++;
                String id = limparIdentificador(mCab.group(1));
                amostraAtual = id;
                ignorarAmostraProEx = ehProEx(id) || ehProEx(linha);
                ignorarAmostraErro = !ignorarAmostraProEx && ehErroTexto(linha);
                if (ignorarAmostraProEx) proEx++;
                else if (ignorarAmostraErro) erros++;
                continue;
            }

            // Bloco Cobas Mira 01/02 (identificador de amostra/controle)
            Matcher mBlocoAmostra = COBAS_BLOCO_AMOSTRA.matcher(linha);
            if (mBlocoAmostra.matches()) {
                blocos++;
                String resto = mBlocoAmostra.group(1).strip();
                amostraAtual = limparIdentificador(resto);
                ignorarAmostraProEx = ehProEx(resto);
                ignorarAmostraErro = !ignorarAmostraProEx && ehErroTexto(resto);
                if (ignorarAmostraProEx) proEx++;
                else if (ignorarAmostraErro) erros++;
                continue;
            }

            // Bloco Cobas Mira 10/11/03 (resultado de exame)
            Matcher mBlocoRes = COBAS_BLOCO_RESULTADO.matcher(linha);
            if (mBlocoRes.matches()) {
                if (ignorarAmostraProEx) { proEx++; continue; }
                if (ignorarAmostraErro) { erros++; continue; }
                String exame = limparExame(mBlocoRes.group(1));
                String valStr = mBlocoRes.group(2).strip();
                String unidade = mBlocoRes.group(3) == null ? "" : mBlocoRes.group(3).strip();
                String flag = mBlocoRes.group(4) == null ? "" : mBlocoRes.group(4).strip();
                if (amostraAtual == null || amostraAtual.isBlank() || exame.isBlank()
                        || ehErroValorOuFlag(valStr, flag) || ehErroTexto(flag)) {
                    erros++;
                    continue;
                }
                adicionar(itens, blocos, parcial, posicao, amostraAtual, exame, valStr, unidade, flag);
                continue;
            }

            // Linha avulsa de PRO EX ou ERRO
            if (ehProEx(linha)) {
                blocos++;
                amostraAtual = null;
                ignorarAmostraProEx = true;
                ignorarAmostraErro = false;
                proEx++;
                continue;
            }
            if (ehErroTexto(linha)) {
                erros++;
                continue;
            }

            // Linha simples de resultado sob uma amostra atual: "GLU 98.4 mg/dL"
            if (amostraAtual != null) {
                Matcher mSimples = RESULTADO_SIMPLES.matcher(linha);
                if (mSimples.matches()) {
                    if (ignorarAmostraProEx) { proEx++; continue; }
                    if (ignorarAmostraErro) { erros++; continue; }
                    String exame = limparExame(mSimples.group(1));
                    String comparador = mSimples.group("comparador");
                    String valStr = mSimples.group(3);
                    String unidade = mSimples.group(4) == null ? "" : mSimples.group(4).strip();
                    String flag = mSimples.group(5) == null ? "" : mSimples.group(5).strip();
                    // O CQ usa o número diretamente no cálculo. Um limite não é uma medição exata.
                    if (exame.isBlank() || ehErroValorOuFlag(valStr, flag) || ehErroTexto(flag)
                            || (comparador != null && (ehProIn(amostraAtual) || unidade.isEmpty()))) {
                        erros++;
                        continue;
                    }
                    adicionar(itens, blocos, parcial, posicao, amostraAtual, exame, valStr, unidade, flag, comparador);
                    continue;
                }
            }

            // Se a linha parece um cabeçalho de PRO IN sem prefixo (ex.: "PRO IN N1")
            if (PRO_IN.matcher(linha).find() && !NUMERO.matcher(linha).matches()) {
                blocos++;
                amostraAtual = limparIdentificador(linha);
                ignorarAmostraProEx = false;
                ignorarAmostraErro = false;
            }
        }

        return new Resultado(List.copyOf(itens), blocos, proEx, erros);
    }

    private static void adicionar(List<Item> itens, int bloco, boolean parcial, String posicao,String identificador, String exame,
                                  String valorTexto, String unidade, String bandeira) {
        adicionar(itens, bloco, parcial, posicao, identificador, exame, valorTexto, unidade, bandeira, null);
    }

    private static void adicionar(List<Item> itens, int bloco, boolean parcial, String posicao,String identificador, String exame,
                                  String valorTexto, String unidade, String bandeira, String comparador) {
        String normalizado = valorTexto.replace(',', '.').strip();
        BigDecimal numero = new BigDecimal(normalizado);
        String tipo = ehProIn(identificador) ? "CQ" : "PACIENTE";
        String un = unidade == null ? "" : unidade.strip();
        if (un.length() > 24) un = un.substring(0, 24);
        String fl = bandeira == null ? "" : bandeira.strip();
        if (fl.length() > 32) fl = fl.substring(0, 32);
        String exibicao = comparador == null ? normalizado : comparador + " " + normalizado;
        itens.add(new Item(tipo, identificador, exame, numero, exibicao, un, fl, bloco, parcial,posicao));
    }

    private static boolean ehProEx(String texto) {
        return texto != null && (PRO_EX.matcher(texto).find()
            || "controle_externo".equals(CobasParser.classificarIdentificador(texto)));
    }

    private static boolean ehProIn(String texto) {
        return texto != null && (PRO_IN.matcher(texto).find()
            || "controle_interno".equals(CobasParser.classificarIdentificador(texto)));
    }

    private static boolean ehErroTexto(String texto) {
        return texto != null && !texto.isBlank() && LINHA_ERRO.matcher(texto).find();
    }

    private static boolean ehErroValorOuFlag(String valor, String flag) {
        if (valor == null || valor.isBlank()) return true;
        String v = valor.strip();
        if (!NUMERO.matcher(v).matches()) return true;
        try {
            BigDecimal n = new BigDecimal(v.replace(',', '.'));
            if (n.abs().compareTo(new BigDecimal("999999")) >= 0 || v.equals("9999") || v.equals("9999.9")) {
                return true;
            }
        } catch (NumberFormatException e) {
            return true;
        }
        if (flag != null && !flag.isBlank() && BANDEIRA_ERRO.matcher(flag.strip()).matches()) {
            return true;
        }
        return false;
    }

    private static String extrairExameAstm(String campo) {
        if (campo == null) return "";
        String[] partes = campo.split("\\^");
        for (int i = partes.length - 1; i >= 0; i--) {
            String p = partes[i].strip();
            if (!p.isEmpty()) return limparExame(p);
        }
        return "";
    }

    private static String limparIdentificador(String texto) {
        String t = texto == null ? "" : texto.strip().replaceAll("\\s+", " ");
        if (t.length() > 80) t = t.substring(0, 80);
        return t;
    }

    private static String limparExame(String texto) {
        String t = texto == null ? "" : texto.strip().toUpperCase(Locale.ROOT);
        if (t.length() > 40) t = t.substring(0, 40);
        return t;
    }
}
