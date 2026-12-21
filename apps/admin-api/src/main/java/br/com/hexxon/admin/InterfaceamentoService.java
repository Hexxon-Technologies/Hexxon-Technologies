package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.http.HttpStatus.*;

@Service
class InterfaceamentoService {
    private static final SecureRandom RNG = new SecureRandom();
    private static final Set<String> MODOS = Set.of("ensaio", "somente_leitura", "operacao");
    private static final Set<String> TRANSPORTES = Set.of("com5", "txt_fechado");
    private static final List<String[]> MAPA_PADRAO_MIRA = List.of(
        new String[]{"GLIC", "Glicose", "mg/dl"},
        new String[]{"GLI2", "Glicose (repetição)", "mg/dl"},
        new String[]{"COL", "Colesterol Total", "mg/dl"},
        new String[]{"COL2", "Colesterol Total (repetição)", "mg/dl"},
        new String[]{"TRI", "Triglicerídeos", "mg/dl"},
        new String[]{"HDL", "Colesterol HDL", "mg/dl"},
        new String[]{"URE", "Ureia", "mg/dl"},
        new String[]{"CRE", "Creatinina", "mg/dl"},
        new String[]{"ACU", "Ácido Úrico", "mg/dl"},
        new String[]{"TGO", "AST (TGO)", "U/l"},
        new String[]{"TGP", "ALT (TGP)", "U/l"},
        new String[]{"GGT", "Gama GT", "U/l"},
        new String[]{"FA", "Fosfatase Alcalina", "U/l"},
        new String[]{"BT", "Bilirrubina Total", "mg/dl"},
        new String[]{"BD", "Bilirrubina Direta", "mg/dl"},
        new String[]{"PT", "Proteínas Totais", "g/dl"},
        new String[]{"ALB", "Albumina", "g/dl"}
    );

    private final PortalCliente portal;
    private final RotinasLabs rotinas;
    private final JdbcClient db;
    private final ObjectMapper json;

    InterfaceamentoService(PortalCliente portal, RotinasLabs rotinas, JdbcClient db, ObjectMapper json) {
        this.portal = portal;
        this.rotinas = rotinas;
        this.db = db;
        this.json = json;
    }

    record EstacaoAuth(UUID id, UUID organizacaoId, UUID unidadeId, String nome, String modelo,
                       String modo, String transporte, String portaSerial, String parametrosSerial,
                       String caminhoTxt, boolean ativa, long revisao) {}

    record EstacaoResumo(UUID id, UUID unidadeId, String unidadeNome, String nome, String modelo,
                         String patrimonio, String adaptador, String modo, String transporte,
                         String portaSerial, JsonNode parametrosSerial, String caminhoTxt,
                         String tokenPrefixo, boolean ativa, long revisao,
                         OffsetDateTime ultimoSinalEm, String estadoEstacao, JsonNode detalheEstacao,
                         long pendentes, long totalFichas, OffsetDateTime criadoEm, OffsetDateTime revogadoEm) {}

    record MapaItem(UUID id, String codigoEquipamento, String exameDestino, String unidadeEsperada,
                    Integer casasDecimais, String flagsAdmitidas, boolean ativo, OffsetDateTime aprovadoEm) {}

    record MedicaoView(UUID id, UUID eventoId, String codigo, String comparador, String valorLiteral,
                       String unidade, String flag, String carimboMaquina, int sequencia,
                       String brutoBloco, OffsetDateTime recebidoEm) {}

    record DecisaoView(UUID id, long revisao, String acao, UUID medicaoId, String codigoCompleto,
                       String atendimento, String amostra, String valorLiteral, String protocolo,
                       String observacao, String autorEmail, OffsetDateTime instante) {}

    record FichaView(UUID id, String sessaoDia, String rodada, String posicao, String sufixo,
                     String categoria, String status, boolean incompleta, boolean ambigua,
                     String motivoRetencao, long revisao, String codigoCompleto, String atendimento,
                     String amostra, UUID medicaoEscolhidaId, String lancamentoProtocolo,
                     String lancamentoObs, OffsetDateTime atualizadoEm,
                     List<MedicaoView> medicoes, List<DecisaoView> decisoes) {}

    record EventoView(UUID id, String eventoExternoId, UUID reciboId, String payloadSha256,
                      String sessaoDia, String rodada, String origem, boolean parcial,
                      int brutoBytes, boolean conflito, OffsetDateTime recebidoEm) {}

    record PainelInterfaceamento(
        List<RotinasLabs.Unidade> unidades,
        UUID unidade,
        LocalDate sessaoDia,
        boolean podeGerirEstacao,
        boolean podeConferir,
        List<EstacaoResumo> estacoes,
        UUID estacaoSelecionada,
        List<MapaItem> mapas,
        List<FichaView> fichas,
        List<FichaView> controles,
        List<EventoView> eventos
    ) {}

    record CriarEstacaoPedido(UUID unidade, String nome, String modelo, String patrimonio,
                              String modo, String transporte, String portaSerial,
                              Integer baud, Integer bits, String parity, Double stops, String flow,
                              String caminhoTxt) {}

    record AtualizarEstacaoPedido(String modo, String transporte, String portaSerial,
                                  Integer baud, Integer bits, String parity, Double stops, String flow,
                                  String caminhoTxt) {}

    record EstacaoCriada(UUID id, String nome, String token, String tokenPrefixo, String portaSerial, String transporte) {}

    record MapaPedido(String codigoEquipamento, String exameDestino, String unidadeEsperada,
                      Integer casasDecimais, String flagsAdmitidas, Boolean ativo) {}

    record ImportarTxtPedido(String nomeArquivo, String rodada, String sessaoDia, String brutoTexto) {}

    record ConferirPedido(long revisao, UUID medicaoId, String codigoCompleto,
                          String atendimento, String amostra, boolean confirmado, String observacao) {}

    record ReabrirPedido(long revisao, String motivo) {}

    record LancarPedido(long revisao, String acao, String protocolo, String observacao) {}

    record EventoEntrada(String eventoId, String sessaoDia, String rodada, String origem,
                         Boolean parcial, String brutoTexto, String payloadSha256) {}

    record EventoRecibo(UUID reciboId, String eventoId, boolean repetido, int blocosProcessados,
                        int fichasAfetadas, String payloadSha256, OffsetDateTime recebidoEm) {}

    record HeartbeatEntrada(String estado, String porta, Long bytesTotal, Integer pendentesLocal,
                            String ultimoErro, String versaoColetor) {}

    record HeartbeatResposta(boolean ok, UUID estacaoId, String modo, String transporte,
                             String portaSerial, JsonNode parametrosSerial, String caminhoTxt,
                             boolean ativa, long revisao, OffsetDateTime servidorEm) {}

    static String sha256Hex(byte[] data) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(data);
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static String sha256Hex(String text) {
        return sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String gerarToken() {
        byte[] bytes = new byte[30];
        RNG.nextBytes(bytes);
        return "hx_est_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String limpar(String s, int max) {
        if (s == null) return "";
        String t = s.strip();
        if (t.length() > max) throw new Falha(BAD_REQUEST, "Campo excede o tamanho permitido.");
        return t;
    }

    private static String exigirTexto(String s, int max, String mensagem) {
        String t = limpar(s, max);
        if (t.isEmpty()) throw new Falha(BAD_REQUEST, mensagem);
        return t;
    }

    private static String validarPorta(String porta) {
        String p = limpar(porta, 64);
        if (p.isEmpty()) return "COM5";
        if (p.matches("(?i)COM[1-9][0-9]*")) return p.toUpperCase(Locale.ROOT);
        if (p.matches("/dev/(?:cu|tty)\\.[A-Za-z0-9._-]+")) return p;
        throw new Falha(BAD_REQUEST, "Informe uma porta serial válida (ex.: COM5 ou /dev/cu.PRINTCOBAS).");
    }

    private String montarParametrosSerial(Integer baud, Integer bits, String parity, Double stops, String flow) {
        int b = baud == null ? 9600 : baud;
        int bt = bits == null ? 8 : bits;
        String pa = parity == null || parity.isBlank() ? "N" : parity.strip().toUpperCase(Locale.ROOT);
        double st = stops == null ? 1.0 : stops;
        String fl = flow == null || flow.isBlank() ? "none" : flow.strip().toLowerCase(Locale.ROOT);
        if (b <= 0 || b > 921600) throw new Falha(BAD_REQUEST, "Velocidade (baud) inválida.");
        if (bt < 5 || bt > 8) throw new Falha(BAD_REQUEST, "Bits de dados inválidos (5 a 8).");
        if (!Set.of("N", "E", "O", "M", "S").contains(pa)) throw new Falha(BAD_REQUEST, "Paridade inválida.");
        if (st != 1.0 && st != 1.5 && st != 2.0) throw new Falha(BAD_REQUEST, "Bits de parada inválidos.");
        if (!Set.of("none", "rtscts", "xonxoff", "dsrdtr").contains(fl)) throw new Falha(BAD_REQUEST, "Fluxo serial inválido.");
        try {
            return json.writeValueAsString(Map.of("baud", b, "bits", bt, "parity", pa, "stops", st, "flow", fl));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private JsonNode lerJson(String raw) {
        try {
            return raw == null || raw.isBlank() ? json.createObjectNode() : json.readTree(raw);
        } catch (JsonProcessingException ex) {
            return json.createObjectNode();
        }
    }

    private PortalCliente.Area autorizarPortal(PortalCliente.Conta conta, UUID vinculo) {
        var area = portal.area(conta, vinculo);
        if (!area.labsDisponivel() || !area.modulosLabs().contains("integracao_cobas")) {
            throw new Falha(FORBIDDEN, "Interfaceamento indisponível para este vínculo.");
        }
        return area;
    }

    private boolean podeGerir(PortalCliente.Area area) {
        return "administrador".equals(area.contexto().papel());
    }

    private boolean podeConferir(PortalCliente.Area area) {
        return "administrador".equals(area.contexto().papel())
            || area.permissoes().contains("conferir_liberar_resultados");
    }

    private EstacaoAuth carregarEstacaoPortal(PortalCliente.Area area, UUID estacaoId) {
        var permitidas = rotinas.unidades(area.contexto());
        var est = db.sql("""
            SELECT id, organizacao_id, unidade_id, nome, modelo, modo, transporte,
                   porta_serial, parametros_serial::text, caminho_txt, ativa, revisao
            FROM labs.interface_estacao
            WHERE id=? AND organizacao_id=?
            """).params(estacaoId, area.contexto().organizacaoId()).query(EstacaoAuth.class).optional()
            .orElseThrow(() -> new Falha(NOT_FOUND, "Estação não encontrada."));
        rotinas.validarUnidade(permitidas, est.unidadeId());
        return est;
    }

    // ==================== AUTENTICAÇÃO DA ESTAÇÃO (COM5 / TXT) ====================

    EstacaoAuth autenticarEstacao(String tokenBruto) {
        if (tokenBruto == null || tokenBruto.isBlank() || tokenBruto.length() > 256) {
            throw new Falha(UNAUTHORIZED, "Token de estação ausente ou inválido.");
        }
        String token = tokenBruto.startsWith("Bearer ") ? tokenBruto.substring(7).strip() : tokenBruto.strip();
        if (!token.startsWith("hx_est_")) {
            throw new Falha(UNAUTHORIZED, "Formato de token de estação inválido.");
        }
        String hash = sha256Hex(token);
        var row = db.sql("""
            SELECT id, organizacao_id, unidade_id, nome, modelo, modo, transporte,
                   porta_serial, parametros_serial::text, caminho_txt, ativa, revisao, token_hash
            FROM labs.interface_estacao
            WHERE token_hash=?
            """).param(hash).query((rs, i) -> Map.entry(
                rs.getString("token_hash"),
                new EstacaoAuth(
                    rs.getObject("id", UUID.class),
                    rs.getObject("organizacao_id", UUID.class),
                    rs.getObject("unidade_id", UUID.class),
                    rs.getString("nome"),
                    rs.getString("modelo"),
                    rs.getString("modo"),
                    rs.getString("transporte"),
                    rs.getString("porta_serial"),
                    rs.getString("parametros_serial"),
                    rs.getString("caminho_txt"),
                    rs.getBoolean("ativa"),
                    rs.getLong("revisao")
                )
            )).optional().orElseThrow(() -> new Falha(UNAUTHORIZED, "Estação não reconhecida."));
        if (!MessageDigest.isEqual(hash.getBytes(StandardCharsets.UTF_8), row.getKey().getBytes(StandardCharsets.UTF_8))) {
            throw new Falha(UNAUTHORIZED, "Token de estação inválido.");
        }
        if (!row.getValue().ativa()) {
            throw new Falha(UNAUTHORIZED, "Estação revogada ou desativada no portal.");
        }
        return row.getValue();
    }

    @Transactional
    HeartbeatResposta registrarHeartbeat(EstacaoAuth est, HeartbeatEntrada h) {
        String estado = limpar(h == null ? "" : h.estado(), 40);
        if (estado.isEmpty()) estado = "online";
        Map<String, Object> detalhe = new LinkedHashMap<>();
        if (h != null) {
            if (h.porta() != null && !h.porta().isBlank()) detalhe.put("porta", limpar(h.porta(), 64));
            if (h.bytesTotal() != null) detalhe.put("bytesTotal", Math.max(0L, h.bytesTotal()));
            if (h.pendentesLocal() != null) detalhe.put("pendentesLocal", Math.max(0, h.pendentesLocal()));
            if (h.ultimoErro() != null && !h.ultimoErro().isBlank()) detalhe.put("ultimoErro", limpar(h.ultimoErro(), 240));
            if (h.versaoColetor() != null && !h.versaoColetor().isBlank()) detalhe.put("versaoColetor", limpar(h.versaoColetor(), 40));
        }
        String detalheJson;
        try {
            detalheJson = json.writeValueAsString(detalhe);
        } catch (JsonProcessingException ex) {
            detalheJson = "{}";
        }
        db.sql("""
            UPDATE labs.interface_estacao
            SET ultimo_sinal_em=now(), estado_estacao=?, detalhe_estacao=?::jsonb
            WHERE id=?
            """).params(estado, detalheJson, est.id()).update();
        return new HeartbeatResposta(true, est.id(), est.modo(), est.transporte(),
            est.portaSerial(), lerJson(est.parametrosSerial()), est.caminhoTxt(),
            est.ativa(), est.revisao(), OffsetDateTime.now());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    EventoRecibo consultarRecibo(EstacaoAuth est, String eventoId) {
        String ext = exigirTexto(eventoId, 128, "Identificador de evento inválido.");
        return db.sql("""
            SELECT recibo_id, evento_externo_id, payload_sha256, recebido_em
            FROM labs.interface_evento
            WHERE estacao_id=? AND evento_externo_id=?
            """).params(est.id(), ext)
            .query((rs, i) -> new EventoRecibo(
                rs.getObject("recibo_id", UUID.class),
                rs.getString("evento_externo_id"),
                true, 0, 0,
                rs.getString("payload_sha256"),
                rs.getObject("recebido_em", OffsetDateTime.class)
            )).optional().orElseThrow(() -> new Falha(NOT_FOUND, "Recibo não encontrado para este evento."));
    }

    @Transactional
    EventoRecibo ingerirEvento(EstacaoAuth est, EventoEntrada entrada) {
        if (entrada == null) throw new Falha(BAD_REQUEST, "Envie os dados do evento.");
        String extId = exigirTexto(entrada.eventoId(), 128, "Informe o identificador único do evento.");
        String bruto = entrada.brutoTexto();
        if (bruto == null || bruto.isBlank()) throw new Falha(BAD_REQUEST, "Texto bruto vazio.");
        byte[] brutoBytes = bruto.getBytes(StandardCharsets.UTF_8);
        if (brutoBytes.length > 512 * 1024) throw new Falha(BAD_REQUEST, "Evento excede 512 KiB.");
        String computedSha = sha256Hex(brutoBytes);
        String informadoSha = limpar(entrada.payloadSha256(), 64).toLowerCase(Locale.ROOT);
        if (!informadoSha.isEmpty() && !informadoSha.equals(computedSha)) {
            throw new Falha(BAD_REQUEST, "Resumo SHA-256 não confere com o texto bruto enviado.");
        }
        LocalDate sessaoDia = (entrada.sessaoDia() == null || entrada.sessaoDia().isBlank())
            ? LocalDate.now() : parseDate(entrada.sessaoDia());
        String rodada = limpar(entrada.rodada(), 24);
        if (rodada.isEmpty()) rodada = "R1";
        String origem = limpar(entrada.origem(), 64);
        if (origem.isEmpty()) origem = est.transporte().toUpperCase(Locale.ROOT);
        boolean parcial = Boolean.TRUE.equals(entrada.parcial());

        // Serializa a ingestão por estação para evitar condição de corrida na detecção de ambiguidade/repetição.
        db.sql("SELECT pg_advisory_xact_lock(hashtextextended(?::text, 39))").param(est.id()).query((r, i) -> true).single();

        var existente = db.sql("""
            SELECT id, recibo_id, payload_sha256, recebido_em
            FROM labs.interface_evento
            WHERE estacao_id=? AND evento_externo_id=?
            """).params(est.id(), extId).query((rs, i) -> Map.of(
                "id", rs.getObject("id", UUID.class),
                "recibo_id", rs.getObject("recibo_id", UUID.class),
                "sha", rs.getString("payload_sha256"),
                "recebido_em", rs.getObject("recebido_em", OffsetDateTime.class)
            )).optional();

        if (existente.isPresent()) {
            var e = existente.get();
            if (computedSha.equals(e.get("sha"))) {
                return new EventoRecibo((UUID) e.get("recibo_id"), extId, true, 0, 0,
                    computedSha, (OffsetDateTime) e.get("recebido_em"));
            }
            db.sql("UPDATE labs.interface_evento SET conflito=true WHERE id=?").param(e.get("id")).update();
            throw new Falha(CONFLICT, "Evento já recebido com conteúdo divergente. Conflito registrado para auditoria.");
        }

        UUID eventoUuid = UUID.randomUUID();
        UUID reciboUuid = UUID.randomUUID();
        OffsetDateTime agora = OffsetDateTime.now();
        db.sql("""
            INSERT INTO labs.interface_evento(id, estacao_id, evento_externo_id, recibo_id, payload_sha256,
                sessao_dia, rodada, origem, parcial, bruto_texto, bruto_bytes, recebido_em)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
            """).params(eventoUuid, est.id(), extId, reciboUuid, computedSha,
                sessaoDia, rodada, origem, parcial, bruto, brutoBytes.length, agora).update();

        db.sql("UPDATE labs.interface_estacao SET ultimo_sinal_em=now() WHERE id=?").param(est.id()).update();

        List<CobasParser.Bloco> blocos = CobasParser.parse(bruto, parcial);
        if (blocos.size() > 500) {
            throw new Falha(BAD_REQUEST, "Lote excede 500 blocos de impressão.");
        }

        int fichasAfetadas = 0;
        for (CobasParser.Bloco bloco : blocos) {
            fichasAfetadas += aplicarBloco(est, eventoUuid, sessaoDia, rodada, bloco);
        }
        recalcularAmbiguidade(est.id(), sessaoDia, rodada);

        return new EventoRecibo(reciboUuid, extId, false, blocos.size(), fichasAfetadas, computedSha, agora);
    }

    private int aplicarBloco(EstacaoAuth est, UUID eventoId, LocalDate sessaoDia, String rodada, CobasParser.Bloco b) {
        String posicao = b.ordem().isEmpty() ? "--" : b.ordem();
        String sufixo = b.identificador().isEmpty() ? b.categoria().toUpperCase(Locale.ROOT) : b.identificador();

        if (!"paciente".equals(b.categoria())) {
            UUID fichaId = UUID.randomUUID();
            String status = "calibracao_cq".equals(b.categoria()) || b.categoria().startsWith("controle_")
                ? "pendente" : "incompleta";
            String motivo = b.motivo().isEmpty()
                ? ("calibracao_cq".equals(b.categoria())
                    ? "Calibração/CQ preservada fora da fila de pacientes."
                    : b.categoria().startsWith("controle_")
                        ? "Controle preservado fora da fila de pacientes."
                        : "Bloco não identificado retido.")
                : b.motivo();
            db.sql("""
                INSERT INTO labs.interface_ficha(id, estacao_id, organizacao_id, unidade_id, sessao_dia, rodada,
                    posicao, sufixo, categoria, status, incompleta, ambigua, motivo_retencao)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                """).params(fichaId, est.id(), est.organizacaoId(), est.unidadeId(), sessaoDia, rodada,
                    posicao, sufixo, b.categoria(), status, b.incompleto(), false, motivo).update();
            int seq = 1;
            if (b.resultados().isEmpty()) {
                db.sql("""
                    INSERT INTO labs.interface_medicao(ficha_id, evento_id, codigo, comparador, valor_literal,
                        unidade, flag, carimbo_maquina, sequencia, bruto_bloco)
                    VALUES (?,?,?,?,?,?,?,?,?,?)
                    """).params(fichaId, eventoId, b.categoria().toUpperCase(Locale.ROOT), "", "", "",
                        b.motivo(), b.carimboLiteral(), seq, b.textoOriginal()).update();
            } else {
                for (CobasParser.Resultado r : b.resultados()) {
                    db.sql("""
                        INSERT INTO labs.interface_medicao(ficha_id, evento_id, codigo, comparador, valor_literal,
                            unidade, flag, carimbo_maquina, sequencia, bruto_bloco)
                        VALUES (?,?,?,?,?,?,?,?,?,?)
                        """).params(fichaId, eventoId, r.codigo(), r.comparador(), r.valor(),
                            r.unidade(), r.flag(), b.carimboLiteral(), seq++, b.textoOriginal()).update();
                }
            }
            return 1;
        }

        var fichaAtualOpt = db.sql("""
            SELECT id, status, incompleta, ambigua, revisao
            FROM labs.interface_ficha
            WHERE estacao_id=? AND sessao_dia=? AND rodada=? AND posicao=? AND sufixo=? AND categoria='paciente'
            ORDER BY criado_em LIMIT 1
            """).params(est.id(), sessaoDia, rodada, posicao, sufixo).query((rs, i) -> Map.of(
                "id", rs.getObject("id", UUID.class),
                "status", rs.getString("status"),
                "incompleta", rs.getBoolean("incompleta"),
                "ambigua", rs.getBoolean("ambigua"),
                "revisao", rs.getLong("revisao")
            )).optional();

        UUID fichaId;
        long revisaoAtual;
        boolean eraConferida = false;
        boolean jaIncompleta = false;
        boolean jaAmbigua = false;

        if (fichaAtualOpt.isEmpty()) {
            fichaId = UUID.randomUUID();
            revisaoAtual = 1L;
            String st = b.incompleto() ? "incompleta" : (temRepeticao(b.resultados()) ? "repeticao" : "pendente");
            String motivo = b.incompleto() ? (b.motivo().isEmpty() ? "Impressão incompleta." : b.motivo())
                : ("repeticao".equals(st) ? "Exame repetido na impressão. Selecione a leitura válida." : "");
            db.sql("""
                INSERT INTO labs.interface_ficha(id, estacao_id, organizacao_id, unidade_id, sessao_dia, rodada,
                    posicao, sufixo, categoria, status, incompleta, ambigua, motivo_retencao)
                VALUES (?,?,?,?,?,?,?,?,'paciente',?,?,false,?)
                """).params(fichaId, est.id(), est.organizacaoId(), est.unidadeId(), sessaoDia, rodada,
                    posicao, sufixo, st, b.incompleto(), motivo).update();
        } else {
            var f = fichaAtualOpt.get();
            fichaId = (UUID) f.get("id");
            revisaoAtual = (Long) f.get("revisao");
            String stAnt = (String) f.get("status");
            eraConferida = "conferida".equals(stAnt) || "lancada".equals(stAnt);
            jaIncompleta = (Boolean) f.get("incompleta");
            jaAmbigua = (Boolean) f.get("ambigua");
        }

        int seqBase = db.sql("SELECT COALESCE(MAX(sequencia), 0) FROM labs.interface_medicao WHERE ficha_id=?")
            .param(fichaId).query(Integer.class).single();
        int seq = seqBase + 1;
        if (b.resultados().isEmpty()) {
            db.sql("""
                INSERT INTO labs.interface_medicao(ficha_id, evento_id, codigo, comparador, valor_literal,
                    unidade, flag, carimbo_maquina, sequencia, bruto_bloco)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """).params(fichaId, eventoId, "PENDENTE", "", "", "", b.motivo(),
                    b.carimboLiteral(), seq, b.textoOriginal()).update();
        } else {
            for (CobasParser.Resultado r : b.resultados()) {
                db.sql("""
                    INSERT INTO labs.interface_medicao(ficha_id, evento_id, codigo, comparador, valor_literal,
                        unidade, flag, carimbo_maquina, sequencia, bruto_bloco)
                    VALUES (?,?,?,?,?,?,?,?,?,?)
                    """).params(fichaId, eventoId, r.codigo(), r.comparador(), r.valor(),
                        r.unidade(), r.flag(), b.carimboLiteral(), seq++, b.textoOriginal()).update();
            }
        }

        if (fichaAtualOpt.isPresent()) {
            boolean agoraIncompleta = jaIncompleta || b.incompleto();
            boolean repetida = existeRepeticaoNoBanco(fichaId);
            String novoStatus = agoraIncompleta ? "incompleta"
                : (repetida ? "repeticao" : (jaAmbigua ? "ambigua" : "pendente"));
            String motivo = agoraIncompleta ? "Impressão parcial recebida. Ficha retida até conciliação."
                : (repetida ? "Nova medição recebida. Reconferência obrigatória."
                : (jaAmbigua ? "Sufixo presente em mais de uma posição na rodada." : ""));
            long novaRev = revisaoAtual + 1;
            db.sql("""
                UPDATE labs.interface_ficha
                SET status=?, incompleta=?, motivo_retencao=?, revisao=?, medicao_escolhida_id=NULL, atualizado_em=now()
                WHERE id=?
                """).params(novoStatus, agoraIncompleta, motivo, novaRev, fichaId).update();
            if (eraConferida) {
                db.sql("""
                    INSERT INTO labs.interface_decisao(ficha_id, revisao, acao, observacao, autor_email)
                    VALUES (?,?,'nova_leitura',?,'estacao:' || ?)
                    """).params(fichaId, novaRev,
                        "Nova impressão recebida pela estação. Conferência anterior invalidada.", est.nome()).update();
            }
        }
        return 1;
    }

    private boolean temRepeticao(List<CobasParser.Resultado> resultados) {
        if (resultados.size() <= 1) return false;
        Map<String, Integer> counts = new HashMap<>();
        for (var r : resultados) {
            String base = normalizarGrupoExame(r.codigo());
            if (counts.merge(base, 1, Integer::sum) > 1) return true;
        }
        return false;
    }

    private boolean existeRepeticaoNoBanco(UUID fichaId) {
        var codigos = db.sql("SELECT codigo FROM labs.interface_medicao WHERE ficha_id=?")
            .param(fichaId).query(String.class).list();
        Map<String, Integer> counts = new HashMap<>();
        for (String c : codigos) {
            if (counts.merge(normalizarGrupoExame(c), 1, Integer::sum) > 1) return true;
        }
        return codigos.size() > 1;
    }

    private static String normalizarGrupoExame(String codigo) {
        if ("GLI2".equals(codigo)) return "GLIC";
        if ("COL2".equals(codigo)) return "COL";
        return codigo;
    }

    private void recalcularAmbiguidade(UUID estacaoId, LocalDate sessaoDia, String rodada) {
        var sufixosAmbiguos = db.sql("""
            SELECT sufixo
            FROM labs.interface_ficha
            WHERE estacao_id=? AND sessao_dia=? AND rodada=? AND categoria='paciente'
            GROUP BY sufixo
            HAVING count(DISTINCT posicao) > 1
            """).params(estacaoId, sessaoDia, rodada).query(String.class).list();
        for (String sufixo : sufixosAmbiguos) {
            db.sql("""
                UPDATE labs.interface_ficha
                SET ambigua=true,
                    status=CASE WHEN status='pendente' THEN 'ambigua' ELSE status END,
                    motivo_retencao=CASE WHEN motivo_retencao='' THEN 'Mais de uma posição com o mesmo sufixo ' || sufixo || ' nesta rodada.' ELSE motivo_retencao END,
                    atualizado_em=now()
                WHERE estacao_id=? AND sessao_dia=? AND rodada=? AND categoria='paciente' AND sufixo=?
                """).params(estacaoId, sessaoDia, rodada, sufixo).update();
        }
    }

    // ==================== PORTAL DO CLIENTE ====================

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    PainelInterfaceamento resumo(PortalCliente.Conta conta, UUID vinculo, UUID unidadeParam,
                                 UUID estacaoParam, String dataParam) {
        var area = autorizarPortal(conta, vinculo);
        var c = area.contexto();
        var unidades = rotinas.unidades(c);
        UUID unidade = unidadeParam != null ? unidadeParam : (unidades.isEmpty() ? null : unidades.get(0).id());
        rotinas.validarUnidade(unidades, unidade);
        LocalDate sessaoDia = (dataParam == null || dataParam.isBlank()) ? LocalDate.now() : parseDate(dataParam);

        var estacoes = db.sql("""
            SELECT e.id, e.unidade_id, u.nome AS unidade_nome, e.nome, e.modelo, e.patrimonio, e.adaptador,
                   e.modo, e.transporte, e.porta_serial, e.parametros_serial::text, e.caminho_txt,
                   e.token_prefixo, e.ativa, e.revisao, e.ultimo_sinal_em, e.estado_estacao,
                   e.detalhe_estacao::text, e.criado_em, e.revogado_em,
                   (SELECT count(*) FROM labs.interface_ficha f
                    WHERE f.estacao_id=e.id AND f.sessao_dia=? AND f.categoria='paciente'
                      AND f.status NOT IN ('conferida','lancada')) AS pendentes,
                   (SELECT count(*) FROM labs.interface_ficha f
                    WHERE f.estacao_id=e.id AND f.sessao_dia=? AND f.categoria='paciente') AS total_fichas
            FROM labs.interface_estacao e
            JOIN admin.unidade u ON u.id=e.unidade_id
            WHERE e.organizacao_id=? AND e.unidade_id=?
            ORDER BY e.ativa DESC, e.criado_em DESC
            """).params(sessaoDia, sessaoDia, c.organizacaoId(), unidade)
            .query((rs, i) -> new EstacaoResumo(
                rs.getObject("id", UUID.class),
                rs.getObject("unidade_id", UUID.class),
                rs.getString("unidade_nome"),
                rs.getString("nome"),
                rs.getString("modelo"),
                rs.getString("patrimonio"),
                rs.getString("adaptador"),
                rs.getString("modo"),
                rs.getString("transporte"),
                rs.getString("porta_serial"),
                lerJson(rs.getString("parametros_serial")),
                rs.getString("caminho_txt"),
                rs.getString("token_prefixo"),
                rs.getBoolean("ativa"),
                rs.getLong("revisao"),
                rs.getObject("ultimo_sinal_em", OffsetDateTime.class),
                rs.getString("estado_estacao"),
                lerJson(rs.getString("detalhe_estacao")),
                rs.getLong("pendentes"),
                rs.getLong("total_fichas"),
                rs.getObject("criado_em", OffsetDateTime.class),
                rs.getObject("revogado_em", OffsetDateTime.class)
            )).list();

        UUID estacaoId = null;
        if (estacaoParam != null && estacoes.stream().anyMatch(e -> e.id().equals(estacaoParam))) {
            estacaoId = estacaoParam;
        } else if (!estacoes.isEmpty()) {
            estacaoId = estacoes.get(0).id();
        }

        List<MapaItem> mapas = List.of();
        List<FichaView> pacientes = new ArrayList<>();
        List<FichaView> controles = new ArrayList<>();
        List<EventoView> eventos = List.of();

        if (estacaoId != null) {
            mapas = db.sql("""
                SELECT id, codigo_equipamento, exame_destino, unidade_esperada,
                       casas_decimais, flags_admitidas, ativo, aprovado_em
                FROM labs.interface_mapa
                WHERE estacao_id=?
                ORDER BY ativo DESC, codigo_equipamento
                """).param(estacaoId).query(MapaItem.class).list();

            eventos = db.sql("""
                SELECT id, evento_externo_id, recibo_id, payload_sha256, sessao_dia::text,
                       rodada, origem, parcial, bruto_bytes, conflito, recebido_em
                FROM labs.interface_evento
                WHERE estacao_id=? AND sessao_dia=?
                ORDER BY recebido_em DESC, id DESC
                LIMIT 50
                """).params(estacaoId, sessaoDia).query(EventoView.class).list();

            var rawFichas = db.sql("""
                SELECT id, sessao_dia::text, rodada, posicao, sufixo, categoria, status,
                       incompleta, ambigua, motivo_retencao, revisao, codigo_completo,
                       atendimento, amostra, medicao_escolhida_id, lancamento_protocolo,
                       lancamento_obs, atualizado_em
                FROM labs.interface_ficha
                WHERE estacao_id=? AND sessao_dia=?
                ORDER BY CASE WHEN categoria='paciente' THEN 0 ELSE 1 END, posicao, criado_em, id
                """).params(estacaoId, sessaoDia).query((rs, i) -> new Object[]{
                    rs.getObject("id", UUID.class), rs.getString("sessao_dia"), rs.getString("rodada"),
                    rs.getString("posicao"), rs.getString("sufixo"), rs.getString("categoria"),
                    rs.getString("status"), rs.getBoolean("incompleta"), rs.getBoolean("ambigua"),
                    rs.getString("motivo_retencao"), rs.getLong("revisao"), rs.getString("codigo_completo"),
                    rs.getString("atendimento"), rs.getString("amostra"),
                    rs.getObject("medicao_escolhida_id", UUID.class),
                    rs.getString("lancamento_protocolo"), rs.getString("lancamento_obs"),
                    rs.getObject("atualizado_em", OffsetDateTime.class)
                }).list();

            for (Object[] f : rawFichas) {
                UUID fid = (UUID) f[0];
                var medicoes = db.sql("""
                    SELECT id, evento_id, codigo, comparador, valor_literal, unidade,
                           flag, carimbo_maquina, sequencia, bruto_bloco, recebido_em
                    FROM labs.interface_medicao
                    WHERE ficha_id=?
                    ORDER BY sequencia, recebido_em
                    """).param(fid).query(MedicaoView.class).list();
                var decisoes = db.sql("""
                    SELECT id, revisao, acao, medicao_id, codigo_completo, atendimento, amostra,
                           valor_literal, protocolo, observacao, autor_email, instante
                    FROM labs.interface_decisao
                    WHERE ficha_id=?
                    ORDER BY revisao DESC, instante DESC
                    """).param(fid).query(DecisaoView.class).list();
                var view = new FichaView(fid, (String) f[1], (String) f[2], (String) f[3], (String) f[4],
                    (String) f[5], (String) f[6], (Boolean) f[7], (Boolean) f[8], (String) f[9],
                    (Long) f[10], (String) f[11], (String) f[12], (String) f[13], (UUID) f[14],
                    (String) f[15], (String) f[16], (OffsetDateTime) f[17], medicoes, decisoes);
                if ("paciente".equals(view.categoria())) pacientes.add(view);
                else controles.add(view);
            }
        }

        return new PainelInterfaceamento(unidades, unidade, sessaoDia, podeGerir(area), podeConferir(area),
            estacoes, estacaoId, mapas, pacientes, controles, eventos);
    }

    @Transactional
    EstacaoCriada criarEstacao(PortalCliente.Conta conta, UUID vinculo, CriarEstacaoPedido p) {
        var area = autorizarPortal(conta, vinculo);
        if (!podeGerir(area)) throw new Falha(FORBIDDEN, "Somente administradores podem cadastrar estações.");
        var unidades = rotinas.unidades(area.contexto());
        UUID unidade = p.unidade() != null ? p.unidade() : (unidades.isEmpty() ? null : unidades.get(0).id());
        rotinas.validarUnidade(unidades, unidade);

        String nome = exigirTexto(p.nome(), 80, "Informe o nome da estação.");
        String modelo = limpar(p.modelo(), 60);
        if (modelo.isEmpty()) modelo = "COBAS MIRA";
        String patrimonio = limpar(p.patrimonio(), 60);
        String modo = limpar(p.modo(), 24);
        if (modo.isEmpty()) modo = "ensaio";
        if (!MODOS.contains(modo)) throw new Falha(BAD_REQUEST, "Modo inválido.");
        String transporte = limpar(p.transporte(), 24);
        if (transporte.isEmpty()) transporte = "com5";
        if (!TRANSPORTES.contains(transporte)) throw new Falha(BAD_REQUEST, "Transporte inválido.");
        String porta = validarPorta(p.portaSerial());
        String paramsSerial = montarParametrosSerial(p.baud(), p.bits(), p.parity(), p.stops(), p.flow());
        String caminhoTxt = limpar(p.caminhoTxt(), 240);
        if (caminhoTxt.isEmpty()) caminhoTxt = "C:\\PrintCobas.Txt";

        String token = gerarToken();
        String hash = sha256Hex(token);
        String prefixo = token.substring(0, 14) + "…";
        UUID id = UUID.randomUUID();

        db.sql("""
            INSERT INTO labs.interface_estacao(id, organizacao_id, unidade_id, nome, modelo, patrimonio,
                adaptador, modo, transporte, porta_serial, parametros_serial, caminho_txt,
                token_hash, token_prefixo, criado_por)
            VALUES (?,?,?,?,?,?,'cobas_mira',?,?,?,?::jsonb,?,?,?,?)
            """).params(id, area.contexto().organizacaoId(), unidade, nome, modelo, patrimonio,
                modo, transporte, porta, paramsSerial, caminhoTxt, hash, prefixo, vinculo).update();

        for (String[] m : MAPA_PADRAO_MIRA) {
            db.sql("""
                INSERT INTO labs.interface_mapa(estacao_id, codigo_equipamento, exame_destino,
                    unidade_esperada, ativo, aprovado_por)
                VALUES (?,?,?,?,true,?)
                """).params(id, m[0], m[1], m[2], vinculo).update();
        }
        return new EstacaoCriada(id, nome, token, prefixo, porta, transporte);
    }

    @Transactional
    Map<String, Object> atualizarEstacao(PortalCliente.Conta conta, UUID vinculo, UUID estacaoId,
                                         AtualizarEstacaoPedido p) {
        var area = autorizarPortal(conta, vinculo);
        if (!podeGerir(area)) throw new Falha(FORBIDDEN, "Somente administradores podem configurar estações.");
        var est = carregarEstacaoPortal(area, estacaoId);
        if (!est.ativa()) throw new Falha(CONFLICT, "Estação revogada não pode ser alterada.");
        String modo = limpar(p.modo(), 24);
        if (modo.isEmpty()) modo = est.modo();
        if (!MODOS.contains(modo)) throw new Falha(BAD_REQUEST, "Modo inválido.");
        String transporte = limpar(p.transporte(), 24);
        if (transporte.isEmpty()) transporte = est.transporte();
        if (!TRANSPORTES.contains(transporte)) throw new Falha(BAD_REQUEST, "Transporte inválido.");
        String porta = p.portaSerial() == null || p.portaSerial().isBlank() ? est.portaSerial() : validarPorta(p.portaSerial());
        String params = (p.baud() == null && p.bits() == null && p.parity() == null && p.stops() == null && p.flow() == null)
            ? est.parametrosSerial() : montarParametrosSerial(p.baud(), p.bits(), p.parity(), p.stops(), p.flow());
        String caminhoTxt = p.caminhoTxt() == null || p.caminhoTxt().isBlank() ? est.caminhoTxt() : limpar(p.caminhoTxt(), 240);

        db.sql("""
            UPDATE labs.interface_estacao
            SET modo=?, transporte=?, porta_serial=?, parametros_serial=?::jsonb, caminho_txt=?, revisao=revisao+1
            WHERE id=?
            """).params(modo, transporte, porta, params, caminhoTxt, estacaoId).update();
        return Map.of("ok", true, "id", estacaoId);
    }

    @Transactional
    EstacaoCriada rotacionarToken(PortalCliente.Conta conta, UUID vinculo, UUID estacaoId) {
        var area = autorizarPortal(conta, vinculo);
        if (!podeGerir(area)) throw new Falha(FORBIDDEN, "Somente administradores podem rotacionar tokens.");
        var est = carregarEstacaoPortal(area, estacaoId);
        if (!est.ativa()) throw new Falha(CONFLICT, "Não é possível rotacionar token de estação revogada.");
        String token = gerarToken();
        String hash = sha256Hex(token);
        String prefixo = token.substring(0, 14) + "…";
        db.sql("UPDATE labs.interface_estacao SET token_hash=?, token_prefixo=?, revisao=revisao+1 WHERE id=?")
            .params(hash, prefixo, estacaoId).update();
        return new EstacaoCriada(est.id(), est.nome(), token, prefixo, est.portaSerial(), est.transporte());
    }

    @Transactional
    Map<String, Object> revogarEstacao(PortalCliente.Conta conta, UUID vinculo, UUID estacaoId) {
        var area = autorizarPortal(conta, vinculo);
        if (!podeGerir(area)) throw new Falha(FORBIDDEN, "Somente administradores podem revogar estações.");
        carregarEstacaoPortal(area, estacaoId);
        db.sql("""
            UPDATE labs.interface_estacao
            SET ativa=false, revogado_em=now(), estado_estacao='revogada', revisao=revisao+1
            WHERE id=?
            """).param(estacaoId).update();
        return Map.of("ok", true, "id", estacaoId);
    }

    @Transactional
    Map<String, Object> salvarMapa(PortalCliente.Conta conta, UUID vinculo, UUID estacaoId, MapaPedido p) {
        var area = autorizarPortal(conta, vinculo);
        if (!podeGerir(area)) throw new Falha(FORBIDDEN, "Somente administradores podem aprovar o mapa de exames.");
        carregarEstacaoPortal(area, estacaoId);
        String cod = exigirTexto(p.codigoEquipamento(), 32, "Informe o código do equipamento.").toUpperCase(Locale.ROOT);
        if (!cod.matches("[A-Z][A-Z0-9-]{0,31}")) throw new Falha(BAD_REQUEST, "Código do equipamento inválido.");
        String dest = exigirTexto(p.exameDestino(), 80, "Informe o exame de destino.");
        String unid = exigirTexto(p.unidadeEsperada(), 24, "Informe a unidade esperada.");
        String flags = limpar(p.flagsAdmitidas(), 120);
        boolean ativo = p.ativo() == null || p.ativo();
        if (p.casasDecimais() != null && (p.casasDecimais() < 0 || p.casasDecimais() > 4)) {
            throw new Falha(BAD_REQUEST, "Casas decimais devem ficar entre 0 e 4.");
        }
        db.sql("""
            INSERT INTO labs.interface_mapa(estacao_id, codigo_equipamento, exame_destino, unidade_esperada,
                casas_decimais, flags_admitidas, ativo, aprovado_por, aprovado_em)
            VALUES (?,?,?,?,?,?,?,?,now())
            ON CONFLICT (estacao_id, codigo_equipamento) DO UPDATE
            SET exame_destino=EXCLUDED.exame_destino, unidade_esperada=EXCLUDED.unidade_esperada,
                casas_decimais=EXCLUDED.casas_decimais, flags_admitidas=EXCLUDED.flags_admitidas,
                ativo=EXCLUDED.ativo, aprovado_por=EXCLUDED.aprovado_por, aprovado_em=now()
            """).params(estacaoId, cod, dest, unid, p.casasDecimais(), flags, ativo, vinculo).update();
        return Map.of("ok", true, "codigoEquipamento", cod);
    }

    @Transactional
    EventoRecibo importarTxtPortal(PortalCliente.Conta conta, UUID vinculo, UUID estacaoId, ImportarTxtPedido p) {
        var area = autorizarPortal(conta, vinculo);
        if (!podeConferir(area)) throw new Falha(FORBIDDEN, "Seu papel não permite importar lotes.");
        var est = carregarEstacaoPortal(area, estacaoId);
        if (!est.ativa()) throw new Falha(CONFLICT, "Estação revogada.");
        String bruto = p == null ? "" : p.brutoTexto();
        if (bruto == null || bruto.isBlank()) throw new Falha(BAD_REQUEST, "Selecione um arquivo TXT não vazio.");
        String sha = sha256Hex(bruto);
        String nome = limpar(p.nomeArquivo(), 80);
        String extId = "PORTAL-TXT-" + sha.substring(0, 24);
        String origem = nome.isEmpty() ? "PORTAL-TXT" : "TXT:" + nome;
        return ingerirEvento(est, new EventoEntrada(extId, p.sessaoDia(), p.rodada(), origem, false, bruto, sha));
    }

    @Transactional
    Map<String, Object> conferirFicha(PortalCliente.Conta conta, UUID vinculo, UUID fichaId, ConferirPedido p) {
        var area = autorizarPortal(conta, vinculo);
        if (!podeConferir(area)) throw new Falha(FORBIDDEN, "Seu papel não permite conferir resultados.");
        if (p == null || !p.confirmado()) {
            throw new Falha(BAD_REQUEST, "Confirme posição, atendimento, amostra e exame antes de registrar.");
        }
        var f = bloquearFichaPortal(area, fichaId, p.revisao());
        if (!"paciente".equals(f.get("categoria"))) {
            throw new Falha(CONFLICT, "Controles e blocos fora da fila não podem ser conferidos como paciente.");
        }
        if ((Boolean) f.get("incompleta")) {
            throw new Falha(CONFLICT, "Impressão incompleta. Ficha permanece retida até conciliação.");
        }
        String statusAtual = (String) f.get("status");
        if ("conferida".equals(statusAtual) || "lancada".equals(statusAtual)) {
            throw new Falha(CONFLICT, "Ficha já conferida. Reabra antes de alterar a escolha.");
        }

        String codigoCompleto = exigirTexto(p.codigoCompleto(), 40, "Informe o código completo da amostra/pedido.");
        String atendimento = exigirTexto(p.atendimento(), 40, "Informe o atendimento.");
        String amostra = exigirTexto(p.amostra(), 40, "Informe a identificação da amostra.");
        String sufixo = (String) f.get("sufixo");
        if (sufixo.matches("[0-9]+")) {
            String digitos = codigoCompleto.replaceAll("[^0-9]", "");
            if (digitos.length() < Math.max(4, sufixo.length() + 1) || !digitos.endsWith(sufixo)) {
                throw new Falha(CONFLICT, "O código completo deve ter pelo menos 4 dígitos (mais longo que o sufixo) e terminar em " + sufixo + ".");
            }
        }
        if (p.medicaoId() == null) throw new Falha(BAD_REQUEST, "Selecione a medição do equipamento.");

        var med = db.sql("""
            SELECT id, codigo, comparador, valor_literal, unidade
            FROM labs.interface_medicao
            WHERE id=? AND ficha_id=?
            """).params(p.medicaoId(), fichaId).query((rs, i) -> Map.of(
                "codigo", rs.getString("codigo"),
                "comparador", rs.getString("comparador"),
                "valor", rs.getString("valor_literal"),
                "unidade", rs.getString("unidade")
            )).optional().orElseThrow(() -> new Falha(BAD_REQUEST, "Medição não encontrada nesta ficha."));

        UUID estacaoId = (UUID) f.get("estacao_id");
        boolean mapeado = db.sql("""
            SELECT EXISTS (
                SELECT 1 FROM labs.interface_mapa
                WHERE estacao_id=? AND codigo_equipamento=? AND ativo
            )
            """).params(estacaoId, med.get("codigo")).query(Boolean.class).single();
        if (!mapeado) {
            throw new Falha(CONFLICT, "Código de exame '" + med.get("codigo") + "' sem mapa ativo aprovado nesta estação.");
        }

        long novaRev = ((Long) f.get("revisao")) + 1;
        String valorFormatado = (med.get("comparador").isEmpty() ? "" : med.get("comparador") + " ")
            + med.get("valor") + (med.get("unidade").isEmpty() ? "" : " " + med.get("unidade"));
        String obs = limpar(p.observacao(), 240);

        db.sql("""
            UPDATE labs.interface_ficha
            SET status='conferida', revisao=?, codigo_completo=?, atendimento=?, amostra=?,
                medicao_escolhida_id=?, atualizado_em=now()
            WHERE id=?
            """).params(novaRev, codigoCompleto, atendimento, amostra, p.medicaoId(), fichaId).update();

        db.sql("""
            INSERT INTO labs.interface_decisao(ficha_id, revisao, acao, medicao_id, codigo_completo,
                atendimento, amostra, valor_literal, observacao, autor_vinculo, autor_email)
            VALUES (?,?,'conferir',?,?,?,?,?,?,?,?)
            """).params(fichaId, novaRev, p.medicaoId(), codigoCompleto, atendimento, amostra,
                valorFormatado, obs, vinculo, conta.getUsername()).update();

        return Map.of("ok", true, "revisao", novaRev, "status", "conferida");
    }

    @Transactional
    Map<String, Object> reabrirFicha(PortalCliente.Conta conta, UUID vinculo, UUID fichaId, ReabrirPedido p) {
        var area = autorizarPortal(conta, vinculo);
        if (!podeConferir(area)) throw new Falha(FORBIDDEN, "Seu papel não permite reabrir conferências.");
        var f = bloquearFichaPortal(area, fichaId, p == null ? -1 : p.revisao());
        String statusAtual = (String) f.get("status");
        if (!"conferida".equals(statusAtual) && !"divergente".equals(statusAtual)) {
            throw new Falha(CONFLICT, "Somente fichas conferidas ou divergentes podem ser reabertas.");
        }
        boolean ambigua = (Boolean) f.get("ambigua");
        boolean repetida = existeRepeticaoNoBanco(fichaId);
        String novoStatus = repetida ? "repeticao" : (ambigua ? "ambigua" : "pendente");
        long novaRev = ((Long) f.get("revisao")) + 1;
        String motivo = limpar(p.motivo(), 240);

        db.sql("""
            UPDATE labs.interface_ficha
            SET status=?, revisao=?, medicao_escolhida_id=NULL, atualizado_em=now()
            WHERE id=?
            """).params(novoStatus, novaRev, fichaId).update();

        db.sql("""
            INSERT INTO labs.interface_decisao(ficha_id, revisao, acao, observacao, autor_vinculo, autor_email)
            VALUES (?,?,'reabrir',?,?,?)
            """).params(fichaId, novaRev, motivo, vinculo, conta.getUsername()).update();

        return Map.of("ok", true, "revisao", novaRev, "status", novoStatus);
    }

    @Transactional
    Map<String, Object> registrarLancamento(PortalCliente.Conta conta, UUID vinculo, UUID fichaId, LancarPedido p) {
        var area = autorizarPortal(conta, vinculo);
        if (!podeConferir(area)) throw new Falha(FORBIDDEN, "Seu papel não permite registrar lançamento no destino.");
        var f = bloquearFichaPortal(area, fichaId, p == null ? -1 : p.revisao());
        String acao = limpar(p.acao(), 24);
        String statusAtual = (String) f.get("status");
        long novaRev = ((Long) f.get("revisao")) + 1;

        if ("lancar".equals(acao)) {
            if (!"conferida".equals(statusAtual)) {
                throw new Falha(CONFLICT, "A ficha precisa estar conferida antes de confirmar lançamento no CompuLab.");
            }
            String protocolo = exigirTexto(p.protocolo(), 80, "Informe o protocolo ou referência do lançamento no CompuLab.");
            String obs = limpar(p.observacao(), 240);
            db.sql("""
                UPDATE labs.interface_ficha
                SET status='lancada', revisao=?, lancamento_protocolo=?, lancamento_obs=?, atualizado_em=now()
                WHERE id=?
                """).params(novaRev, protocolo, obs, fichaId).update();
            db.sql("""
                INSERT INTO labs.interface_decisao(ficha_id, revisao, acao, codigo_completo, atendimento, amostra,
                    protocolo, observacao, autor_vinculo, autor_email)
                VALUES (?,?,'lancar',?,?,?,?,?,?,?)
                """).params(fichaId, novaRev, f.get("codigo_completo"), f.get("atendimento"), f.get("amostra"),
                    protocolo, obs, vinculo, conta.getUsername()).update();
            return Map.of("ok", true, "revisao", novaRev, "status", "lancada");
        } else if ("divergencia".equals(acao)) {
            if (!"conferida".equals(statusAtual) && !"lancada".equals(statusAtual)) {
                throw new Falha(CONFLICT, "Sinalize divergência apenas em fichas conferidas ou lançadas.");
            }
            String obs = exigirTexto(p.observacao(), 240, "Descreva a divergência encontrada no CompuLab.");
            db.sql("""
                UPDATE labs.interface_ficha
                SET status='divergente', revisao=?, lancamento_obs=?, atualizado_em=now()
                WHERE id=?
                """).params(novaRev, obs, fichaId).update();
            db.sql("""
                INSERT INTO labs.interface_decisao(ficha_id, revisao, acao, codigo_completo, atendimento, amostra,
                    observacao, autor_vinculo, autor_email)
                VALUES (?,?,'divergencia',?,?,?,?,?,?)
                """).params(fichaId, novaRev, f.get("codigo_completo"), f.get("atendimento"), f.get("amostra"),
                    obs, vinculo, conta.getUsername()).update();
            return Map.of("ok", true, "revisao", novaRev, "status", "divergente");
        }
        throw new Falha(BAD_REQUEST, "Ação de lançamento inválida (use 'lancar' ou 'divergencia').");
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    String baixarTxtBruto(PortalCliente.Conta conta, UUID vinculo, UUID estacaoId, String dataParam) {
        var area = autorizarPortal(conta, vinculo);
        carregarEstacaoPortal(area, estacaoId);
        LocalDate sessaoDia = (dataParam == null || dataParam.isBlank()) ? LocalDate.now() : parseDate(dataParam);
        var blocos = db.sql("""
            SELECT bruto_texto FROM labs.interface_evento
            WHERE estacao_id=? AND sessao_dia=?
            ORDER BY recebido_em, id
            """).params(estacaoId, sessaoDia).query(String.class).list();
        return String.join("", blocos);
    }

    private Map<String, Object> bloquearFichaPortal(PortalCliente.Area area, UUID fichaId, long revisaoEsperada) {
        var permitidas = rotinas.unidades(area.contexto());
        var f = db.sql("""
            SELECT id, estacao_id, unidade_id, categoria, status, incompleta, ambigua,
                   sufixo, revisao, codigo_completo, atendimento, amostra
            FROM labs.interface_ficha
            WHERE id=? AND organizacao_id=?
            FOR UPDATE
            """).params(fichaId, area.contexto().organizacaoId()).query((rs, i) -> {
                Map<String, Object> m = new HashMap<>();
                m.put("id", rs.getObject("id", UUID.class));
                m.put("estacao_id", rs.getObject("estacao_id", UUID.class));
                m.put("unidade_id", rs.getObject("unidade_id", UUID.class));
                m.put("categoria", rs.getString("categoria"));
                m.put("status", rs.getString("status"));
                m.put("incompleta", rs.getBoolean("incompleta"));
                m.put("ambigua", rs.getBoolean("ambigua"));
                m.put("sufixo", rs.getString("sufixo"));
                m.put("revisao", rs.getLong("revisao"));
                m.put("codigo_completo", rs.getString("codigo_completo"));
                m.put("atendimento", rs.getString("atendimento"));
                m.put("amostra", rs.getString("amostra"));
                return m;
            }).optional().orElseThrow(() -> new Falha(NOT_FOUND, "Ficha não encontrada."));
        rotinas.validarUnidade(permitidas, (UUID) f.get("unidade_id"));
        if (((Long) f.get("revisao")) != revisaoEsperada) {
            throw new Falha(CONFLICT, "A fila mudou. Atualize antes de conferir novamente.");
        }
        return f;
    }

    private static LocalDate parseDate(String s) {
        try {
            return LocalDate.parse(s.strip());
        } catch (Exception ex) {
            throw new Falha(BAD_REQUEST, "Data inválida (use AAAA-MM-DD).");
        }
    }
}
