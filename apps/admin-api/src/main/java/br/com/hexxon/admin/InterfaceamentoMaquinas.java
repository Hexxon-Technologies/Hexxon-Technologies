package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import jakarta.servlet.http.HttpServletRequest;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import static br.com.hexxon.admin.RotinasLabs.texto;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/interfaceamento")
class InterfaceamentoMaquinas {
    private static final Set<String> MODELOS = Set.of("COBAS_MIRA");
    private static final Set<String> PARIDADES = Set.of("NONE", "EVEN", "ODD");
    private static final SecureRandom RNG = new SecureRandom();
    private static final DateTimeFormatter DATA_BR = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter HORA_BR = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final RotinasLabs rotinas;
    private final PortalCliente portal;
    private final Qualidade qualidade;
    private final JdbcClient db;
    private final ObjectMapper mapper;

    InterfaceamentoMaquinas(RotinasLabs rotinas, PortalCliente portal, Qualidade qualidade, JdbcClient db, ObjectMapper mapper) {
        this.rotinas = rotinas;
        this.portal = portal;
        this.qualidade = qualidade;
        this.db = db;
        this.mapper = mapper;
    }

    record ModeloOpcao(String codigo, String nome, String fabricante) {}
    record MaquinaResumo(UUID id, String nome, String localizacao, String modelo, String modeloNome,
                         boolean ativo, String portaSerial, int baudRate, String tokenPrefixo,
                         OffsetDateTime ultimoSinal, boolean conectada,
                         long pendentesCq, long pendentesPacientes, long lotesConferidos) {}
    record Painel(List<RotinasLabs.Unidade> unidades, UUID unidade, LocalDate hoje,
                  List<ModeloOpcao> modelos, List<MaquinaResumo> maquinas) {}

    record NovaMaquina(UUID unidade, String nome, String localizacao, String modelo) {}
    record MaquinaCriada(UUID id, String token, String tokenPrefixo) {}

    record ConfigMaquina(UUID id, String nome, String localizacao, String modelo, String modeloNome,
                         String tokenPrefixo, String portaSerial, int baudRate, int dataBits,
                         String paridade, int stopBits, int timeoutBlocoMs,
                         Map<String, String> mapeamentoExames,
                         OffsetDateTime ultimoSinal, boolean conectada, String ultimoIp) {}

    record LeituraPendente(UUID id, String tipo, String identificador, String exame,
                           BigDecimal valor, String valorTexto, String unidadeMedida,
                           String bandeira, OffsetDateTime recebidoEm, UUID txtId, int bloco, boolean intermediario,UUID materialEscolhido,LocalDate diaEscolhido,
                           String posicao,LocalDate dataRotina) {
        boolean parcialDe(LeituraPendente outro) {
            return intermediario && !outro.intermediario && "CQ".equals(tipo) && "CQ".equals(outro.tipo)
                && dataRotina.equals(outro.dataRotina) && identificador.equals(outro.identificador)
                && exame.equals(outro.exame) && Objects.equals(posicao,outro.posicao)
                && (txtId.equals(outro.txtId)?bloco<outro.bloco:!recebidoEm.isAfter(outro.recebidoEm));
        }
        String conjunto() { return txtId+"|"+bloco+"|"+identificador; }
        String chave() { return tipo+"|"+("CQ".equals(tipo)?conjunto():identificador)+"|"+exame; }
    }

    record GrupoExame(String chave, String identificador, String exame, String unidadeMedida,
                      UUID referenciaSugeridaId, List<LeituraPendente> leituras) {}

    record GrupoPaciente(String identificador, List<GrupoExame> exames) {}

    record RefBio(UUID id, String nome, String nivel, String lote, String equipamento,
                  String medida, LocalDate inicio, LocalDate fim,UUID materialId,int canal,
                  String codigo, BigDecimal limite, BigDecimal alvo, BigDecimal dp,boolean repetida) {}

    record RotinaDetalhe(ConfigMaquina maquina, LocalDate hoje, boolean podeEnviarCq,
                         List<RefBio> referenciasBioquimica,
                         List<GrupoExame> gruposCq, List<GrupoPaciente> gruposPacientes,
                         int totalPendentesCq, int totalPendentesPacientes) {}

    record TxtItem(UUID id, LocalDate dataRotina, String origem, OffsetDateTime recebidoEm,
                   int totalBlocos, String conteudo) {}

    record IngestManual(UUID unidade, String conteudo, boolean simulacao) {}

    record ConfirmacaoPedido(UUID unidade, LocalDate dataRotina, String rodada,
                             boolean enviarParaCq,
                             Map<String, UUID> escolhas,
                             Map<String, UUID> mapeamentoCq,Map<String,BigDecimal> limites,
                             Map<String,String> motivos,Set<UUID> previa,UUID requisicao) {}

    record ConfirmacaoResposta(UUID loteId, LocalDate dataRotina, int totalCq, int totalPacientes,
                               int totalExames, int cqEnviados, UUID cqGrupoId) {}

    record LoteResumo(UUID id, LocalDate dataRotina, int totalCq, int totalPacientes,
                      int totalExames, int cqEnviados, UUID cqGrupoId,
                      String conferidoPor, OffsetDateTime conferidoEm) {}

    record LoteDetalhe(LoteResumo lote, Map<String, Object> resumo) {}

    record ConfigPedido(UUID unidade, String nome, String localizacao, String portaSerial,
                        Integer baudRate, Integer dataBits, String paridade, Integer stopBits,
                        Integer timeoutBlocoMs, Map<String, String> mapeamentoExames,
                        boolean rotacionarToken) {}

    record MaquinaRow(UUID id, UUID organizacaoId, UUID unidadeId, String nome, String localizacao,
                      String modelo, boolean ativo, String tokenPrefixo, String portaSerial,
                      int baudRate, int dataBits, String paridade, int stopBits, int timeoutBlocoMs,
                      String mapeamentoJson, OffsetDateTime ultimoSinal, String ultimoIp) {}

    static String sha256(String valor) {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(valor.getBytes(StandardCharsets.UTF_8));
            var sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String gerarToken() {
        byte[] bytes = new byte[24];
        RNG.nextBytes(bytes);
        var sb = new StringBuilder("hx_cobas_");
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static boolean estaConectada(OffsetDateTime ultimoSinal) {
        return ultimoSinal != null && Duration.between(ultimoSinal, OffsetDateTime.now()).toMinutes() <= 3;
    }

    private static String nomeModelo(String codigo) {
        return "COBAS_MIRA".equals(codigo) ? "COBAS MIRA" : codigo;
    }

    private static void exigir(boolean ok, String erro) {
        if (!ok) throw new Falha(BAD_REQUEST, erro);
    }

    private static String opcional(String valor, int limite) {
        return valor == null || valor.isBlank() ? "" : texto(valor, limite);
    }

    private Map<String, String> lerMapa(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return mapper.readValue(json, new TypeReference<LinkedHashMap<String, String>>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }

    private MaquinaRow buscarMaquina(UUID org, UUID unidade, UUID id) {
        return db.sql("""
            SELECT id, organizacao_id, unidade_id, nome, localizacao, modelo, ativo,
                   token_prefixo, porta_serial, baud_rate, data_bits, paridade, stop_bits,
                   timeout_bloco_ms, mapeamento_exames::text AS mapeamento_json,
                   ultimo_sinal, ultimo_ip
            FROM labs.interfaceamento_maquina
            WHERE organizacao_id=? AND unidade_id=? AND id=? AND ativo
            """).params(org, unidade, id).query(MaquinaRow.class).optional()
            .orElseThrow(() -> new Falha(NOT_FOUND, "Máquina não encontrada nesta unidade."));
    }

    @GetMapping
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Painel listar(@AuthenticationPrincipal PortalCliente.Conta conta, @PathVariable UUID vinculo,
                         @RequestParam(required = false) UUID unidade) {
        var c = rotinas.acesso(conta, vinculo, "equipamentos");
        var unidades = rotinas.unidades(c);
        if (unidade == null && !unidades.isEmpty()) unidade = unidades.get(0).id();
        rotinas.validarUnidade(unidades, unidade);

        record Row(UUID id, String nome, String localizacao, String modelo, boolean ativo,
                   String portaSerial, int baudRate, String tokenPrefixo, OffsetDateTime ultimoSinal,
                   long pendentesCq, long pendentesPacientes, long lotesConferidos) {}

        var rows = db.sql("""
            SELECT m.id, m.nome, m.localizacao, m.modelo, m.ativo,
                   m.porta_serial, m.baud_rate, m.token_prefixo, m.ultimo_sinal,
                   (SELECT count(*) FROM labs.interfaceamento_resultado r
                    WHERE r.maquina_id=m.id AND r.status='PENDENTE' AND r.tipo='CQ') AS pendentes_cq,
                   (SELECT count(*) FROM labs.interfaceamento_resultado r
                    WHERE r.maquina_id=m.id AND r.status='PENDENTE' AND r.tipo='PACIENTE') AS pendentes_pacientes,
                   (SELECT count(*) FROM labs.interfaceamento_lote l
                    WHERE l.maquina_id=m.id) AS lotes_conferidos
            FROM labs.interfaceamento_maquina m
            WHERE m.organizacao_id=? AND m.unidade_id=? AND m.ativo
            ORDER BY m.nome, m.criado_em
            """).params(c.organizacaoId(), unidade).query(Row.class).list();

        var maquinas = rows.stream().map(r -> new MaquinaResumo(
            r.id(), r.nome(), r.localizacao(), r.modelo(), nomeModelo(r.modelo()), r.ativo(),
            r.portaSerial(), r.baudRate(), r.tokenPrefixo(), r.ultimoSinal(),
            estaConectada(r.ultimoSinal()), r.pendentesCq(), r.pendentesPacientes(), r.lotesConferidos()
        )).toList();

        return new Painel(
            unidades, unidade, LocalDate.now(),
            List.of(new ModeloOpcao("COBAS_MIRA", "COBAS MIRA", "Roche")),
            maquinas
        );
    }

    @PostMapping("/maquinas")
    @Transactional
    public MaquinaCriada criar(@AuthenticationPrincipal PortalCliente.Conta conta, @PathVariable UUID vinculo,
                               @RequestBody NovaMaquina d) {
        var c = rotinas.acesso(conta, vinculo, "equipamentos");
        rotinas.validarUnidade(rotinas.unidades(c), d.unidade());
        String nome = texto(d.nome(), 100);
        String localizacao = opcional(d.localizacao(), 128);
        String modelo = texto(d.modelo(), 40).toUpperCase(Locale.ROOT);
        exigir(MODELOS.contains(modelo), "Modelo indisponível para interfaceamento. Selecione COBAS MIRA.");

        UUID id = UUID.randomUUID();
        String token = gerarToken();
        String hash = sha256(token);
        String prefixo = token.substring(0, 14) + "…";

        db.sql("""
            INSERT INTO labs.interfaceamento_maquina
              (id, organizacao_id, unidade_id, nome, localizacao, modelo, token_hash, token_prefixo, criado_por)
            VALUES (?,?,?,?,?,?,?,?,?)
            """).params(id, c.organizacaoId(), d.unidade(), nome, localizacao, modelo, hash, prefixo, vinculo).update();

        return new MaquinaCriada(id, token, prefixo);
    }

    @GetMapping("/maquinas/{id}")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RotinaDetalhe detalhe(@AuthenticationPrincipal PortalCliente.Conta conta, @PathVariable UUID vinculo,
                                 @PathVariable UUID id, @RequestParam UUID unidade,@RequestParam(required=false) LocalDate data) {
        var area = portal.area(conta, vinculo);
        if (!area.modulosLabs().contains("manutencao_temperaturas")) {
            throw new Falha(FORBIDDEN, "Rotina indisponível para este vínculo.");
        }
        var c = area.contexto();
        rotinas.validarUnidade(rotinas.unidades(c), unidade);

        var m = buscarMaquina(c.organizacaoId(), unidade, id);
        var mapa = lerMapa(m.mapeamentoJson());
        var config = new ConfigMaquina(
            m.id(), m.nome(), m.localizacao(), m.modelo(), nomeModelo(m.modelo()),
            m.tokenPrefixo(), m.portaSerial(), m.baudRate(), m.dataBits(),
            m.paridade(), m.stopBits(), m.timeoutBlocoMs(), mapa,
            m.ultimoSinal(), estaConectada(m.ultimoSinal()), m.ultimoIp()
        );

        boolean podeCq = area.modulosLabs().contains("controle_qualidade")
            && area.permissoes().contains("registrar_cq");

        LocalDate hoje = data==null?LocalDate.now():data;
        exigir(!hoje.isAfter(LocalDate.now()),"Confira a data da rotina.");
        List<RefBio> refsBio = podeCq ? referenciasMaquina(id,hoje) : List.of();

        var pendentes = db.sql("""
            SELECT id, tipo, identificador, exame_codigo AS exame, valor, valor_texto,
                   unidade_medida, bandeira, recebido_em,txt_id,bloco,intermediario,material_escolhido,dia_escolhido,posicao,data_rotina
            FROM labs.interfaceamento_resultado
            WHERE organizacao_id=? AND unidade_id=? AND maquina_id=? AND status='PENDENTE'
            ORDER BY recebido_em ASC,txt_id,bloco,identificador,exame_codigo,id
            """).params(c.organizacaoId(), unidade, id).query(LeituraPendente.class).list();

        var cqMap = new LinkedHashMap<String, List<LeituraPendente>>();
        var pacMap = new LinkedHashMap<String, LinkedHashMap<String, List<LeituraPendente>>>();
        int totalCq = 0, totalPac = 0;

        for (var p : pendentes) {
            if ("CQ".equals(p.tipo())) {
                totalCq++;
                String chave = p.chave();
                cqMap.computeIfAbsent(chave, k -> new ArrayList<>()).add(p);
            } else {
                totalPac++;
                pacMap.computeIfAbsent(p.identificador(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(p.exame(), k -> new ArrayList<>()).add(p);
            }
        }

        var gruposCq = new ArrayList<GrupoExame>();
        for (var entry : cqMap.entrySet()) {
            var primeiro = entry.getValue().get(0);
            var opcoes=candidatos(primeiro,refsBio);
            boolean ambiguo=primeiro.materialEscolhido()==null && canal(primeiro.identificador())==0 && refsBio.stream().map(RefBio::materialId).distinct().count()>1;
            UUID refSug=!ambiguo && opcoes.size()==1?opcoes.getFirst().id():null;
            gruposCq.add(new GrupoExame(entry.getKey(), primeiro.identificador(), primeiro.exame(),
                primeiro.unidadeMedida(), refSug, entry.getValue()));
        }

        var gruposPac = new ArrayList<GrupoPaciente>();
        for (var pacEntry : pacMap.entrySet()) {
            var exames = new ArrayList<GrupoExame>();
            for (var exEntry : pacEntry.getValue().entrySet()) {
                var primeiro = exEntry.getValue().get(0);
                String chave = "PACIENTE|" + pacEntry.getKey() + "|" + exEntry.getKey();
                exames.add(new GrupoExame(chave, pacEntry.getKey(), exEntry.getKey(),
                    primeiro.unidadeMedida(), null, exEntry.getValue()));
            }
            gruposPac.add(new GrupoPaciente(pacEntry.getKey(), exames));
        }

        return new RotinaDetalhe(config, hoje, podeCq, refsBio, gruposCq, gruposPac, totalCq, totalPac);
    }

    private List<RefBio> referenciasMaquina(UUID maquina,LocalDate data) {
        // A linha vazia do LEFT JOIN mantém o frasco como opção mesmo sem exame mapeado.
        return db.sql("""
            SELECT r.id,r.nome,m.nome nivel,m.lote,m.equipamento,r.medida,r.inicio,r.fim,m.id material_id,
                   m.canal,c.codigo,h.cv_limite limite,r.alvo,r.dp,coalesce(h.data=?,false) repetida
            FROM labs.cq_material m
            LEFT JOIN labs.cq_referencia r ON r.material_id=m.id AND r.inicio<=? AND (r.fim IS NULL OR r.fim>=?)
                AND EXISTS(SELECT FROM labs.cq_exame e WHERE e.id=r.exame_id AND e.ativo)
            LEFT JOIN labs.cq_codigo c ON c.maquina=m.maquina AND c.exame=r.exame_id
                AND c.inicio<=? AND (c.fim IS NULL OR c.fim>=?)
            LEFT JOIN LATERAL (
                SELECT l.cv_limite,l.data FROM labs.cq_leitura l JOIN labs.cq_referencia v ON v.id=l.referencia
                WHERE v.material_id=m.id AND v.exame_id=r.exame_id AND l.data<=? AND NOT l.anulada
                AND NOT EXISTS(SELECT FROM labs.cq_leitura x WHERE x.id=l.id AND x.revisao>l.revisao)
                ORDER BY l.data DESC,l.instante DESC LIMIT 1
            ) h ON true
            WHERE m.maquina=? AND m.inicio<=? AND (m.fim IS NULL OR m.fim>=?) ORDER BY m.canal,r.nome
            """).params(data,data,data,data,data,data,maquina,data,data).query(RefBio.class).list();
    }

    static int canal(String texto) {
        return switch(texto.strip().toUpperCase(Locale.ROOT).replaceAll("[ _-]+"," ")) {
            case "PRO IN","PROIN" -> 0;
            case "PRO IN 1","PRO IN N1","PROIN 1" -> 1;
            case "PRO IN 2","PRO IN N2","PROIN 2" -> 2;
            default -> -1;
        };
    }

    static List<RefBio> candidatos(LeituraPendente p,List<RefBio> refs) {
        int n=canal(p.identificador());
        if(p.intermediario() || n<0) return List.of();
        return refs.stream().filter(r->(n==0 || r.canal()==n) && r.codigo()!=null
            && (p.materialEscolhido()==null || p.materialEscolhido().equals(r.materialId()))
            && r.codigo().equalsIgnoreCase(p.exame().strip()) && r.medida().equalsIgnoreCase(p.unidadeMedida().strip())).toList();
    }

    private static String normalizar(String s) {
        if (s == null) return "";
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
            .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
            .toLowerCase(Locale.ROOT).strip();
    }

    @GetMapping("/maquinas/{id}/txt")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<TxtItem> listarTxt(@AuthenticationPrincipal PortalCliente.Conta conta, @PathVariable UUID vinculo,
                                   @PathVariable UUID id, @RequestParam UUID unidade,
                                   @RequestParam(required = false) LocalDate data) {
        var c = rotinas.acesso(conta, vinculo, "equipamentos");
        rotinas.validarUnidade(rotinas.unidades(c), unidade);
        buscarMaquina(c.organizacaoId(), unidade, id);
        if (data != null) {
            return db.sql("""
                SELECT id, data_rotina, origem, recebido_em, total_blocos, conteudo
                FROM labs.interfaceamento_txt
                WHERE organizacao_id=? AND unidade_id=? AND maquina_id=? AND data_rotina=?
                ORDER BY recebido_em DESC LIMIT 100
                """).params(c.organizacaoId(), unidade, id, data).query(TxtItem.class).list();
        }
        return db.sql("""
            SELECT id, data_rotina, origem, recebido_em, total_blocos, conteudo
            FROM labs.interfaceamento_txt
            WHERE organizacao_id=? AND unidade_id=? AND maquina_id=?
            ORDER BY recebido_em DESC LIMIT 50
            """).params(c.organizacaoId(), unidade, id).query(TxtItem.class).list();
    }

    @PostMapping("/maquinas/{id}/ingestar")
    @Transactional
    public Map<String, Object> ingestarManual(@AuthenticationPrincipal PortalCliente.Conta conta,
                                              @PathVariable UUID vinculo, @PathVariable UUID id,
                                              @RequestBody IngestManual d) {
        var c = rotinas.acesso(conta, vinculo, "equipamentos");
        rotinas.validarUnidade(rotinas.unidades(c), d.unidade());
        var m = buscarMaquina(c.organizacaoId(), d.unidade(), id);
        String conteudo = d.simulacao() ? exemploCobasMira() : (d.conteudo() == null ? "" : d.conteudo());
        exigir(!conteudo.isBlank() && conteudo.length() <= 500_000, "Informe o conteúdo TXT do COBAS MIRA.");
        return gravarTxtEResultados(m, conteudo, d.simulacao() ? "simulacao" : "manual", null);
    }

    Map<String, Object> gravarTxtEResultados(MaquinaRow m, String conteudo, String origem, String ip) {
        db.sql("SELECT id FROM labs.interfaceamento_maquina WHERE id=? FOR UPDATE").param(m.id()).query(UUID.class).single();
        var parsed = CobasMiraParser.parse(conteudo);
        UUID txtId = UUID.randomUUID();
        String fonte=parsed.itens().stream().anyMatch(i->"CQ".equals(i.tipo()))?sha256(conteudo):null;
        LocalDate hoje = LocalDate.now();
        int gravados=db.sql("""
            INSERT INTO labs.interfaceamento_txt
              (id, maquina_id, organizacao_id, unidade_id, data_rotina, conteudo, origem,
               total_blocos, ignorados_pro_ex, ignorados_erro,fonte_cq)
            VALUES (?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(maquina_id,data_rotina,fonte_cq) DO NOTHING
            """).params(txtId, m.id(), m.organizacaoId(), m.unidadeId(), hoje, conteudo, origem,
                parsed.totalBlocos(), parsed.ignoradosProEx(), parsed.ignoradosErro(),fonte).update();
        if(gravados==0) {
            var anterior=db.sql("SELECT id FROM labs.interfaceamento_txt WHERE maquina_id=? AND data_rotina=? AND fonte_cq=?")
                .params(m.id(),hoje,fonte).query(UUID.class).single();
            return Map.of("ok",true,"txtId",anterior,"resultadosAceitos",0,"reenvio",true,"ignoradosProEx",0,"ignoradosErro",0);
        }

        // Não casar por posição isolada. Somente um complemento inequívoco, com o mesmo
        // identificador, código, unidade, bandeira e valor, substitui o parcial.
        for (var item : parsed.itens()) {
            db.sql("""
                INSERT INTO labs.interfaceamento_resultado
                  (id, maquina_id, txt_id, organizacao_id, unidade_id, data_rotina,
                   tipo, identificador, exame_codigo, valor, valor_texto, unidade_medida, bandeira, status,bloco,intermediario,posicao)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,'PENDENTE',?,?,?)
                """).params(UUID.randomUUID(), m.id(), txtId, m.organizacaoId(), m.unidadeId(), hoje,
                    item.tipo(), item.identificador(), item.exame(), item.valor(), item.valorTexto(),
                    item.unidade(), item.bandeira(),item.bloco(),item.intermediario(),item.posicao()).update();
        }

        if(fonte!=null) db.sql("""
            WITH pares AS (
              SELECT a.id parcial,b.id final_id,count(*) OVER (PARTITION BY a.id) AS finais,
                     count(*) OVER (PARTITION BY b.id) AS parciais
              FROM labs.interfaceamento_resultado a JOIN labs.interfaceamento_resultado b
                ON a.maquina_id=b.maquina_id AND a.data_rotina=b.data_rotina AND a.posicao=b.posicao
                AND a.identificador=b.identificador AND a.exame_codigo=b.exame_codigo
                AND a.valor=b.valor AND a.unidade_medida=b.unidade_medida AND a.bandeira=b.bandeira
              WHERE a.intermediario AND NOT b.intermediario AND b.txt_id=? AND a.status='PENDENTE'
                AND a.tipo='CQ' AND b.tipo='CQ' AND (a.txt_id<>b.txt_id OR a.bloco<b.bloco))
            UPDATE labs.interfaceamento_resultado SET status='DESCARTADO',complementado_por=pares.final_id
            FROM pares WHERE id=pares.parcial AND finais=1 AND parciais=1
            """).param(txtId).update();

        db.sql("""
            UPDATE labs.interfaceamento_maquina
            SET ultimo_sinal=now(), ultimo_ip=coalesce(?, ultimo_ip), atualizado_em=now()
            WHERE id=?
            """).params(ip, m.id()).update();

        return Map.of(
            "ok", true,
            "txtId", txtId,
            "resultadosAceitos", parsed.itens().size(),
            "ignoradosProEx", parsed.ignoradosProEx(),
            "ignoradosErro", parsed.ignoradosErro()
        );
    }

    record RevisaoParcial(UUID unidade,UUID leitura,String motivo) {}

    @PostMapping("/maquinas/{id}/revisar-parcial")
    @Transactional
    public Map<String,Boolean> revisarParcial(@AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,@PathVariable UUID id,@RequestBody RevisaoParcial d) {
        var c=rotinas.qualidade(conta,vinculo,d.unidade(),"registrar_cq");
        rotinas.acesso(conta,vinculo,"equipamentos");
        buscarMaquina(c.organizacaoId(),d.unidade(),id);
        db.sql("SELECT id FROM labs.interfaceamento_maquina WHERE id=? FOR UPDATE").param(id).query(UUID.class).single();
        int n=db.sql("""
            UPDATE labs.interfaceamento_resultado SET status='DESCARTADO',revisado_por=?,revisado_em=now(),justificativa_parcial=?
            WHERE organizacao_id=? AND unidade_id=? AND maquina_id=? AND id=? AND tipo='CQ'
              AND status='PENDENTE' AND intermediario
            """).params(vinculo,Qualidade.texto(d.motivo(),240,true),c.organizacaoId(),d.unidade(),id,d.leitura()).update();
        exigir(n==1,"O relatório intermediário mudou. Atualize a rotina.");
        return Map.of("ok",true);
    }

    @PostMapping("/maquinas/{id}/conferir")
    @Transactional
    public ConfirmacaoResposta conferir(@AuthenticationPrincipal PortalCliente.Conta conta,
                                        @PathVariable UUID vinculo, @PathVariable UUID id,
                                        @RequestBody ConfirmacaoPedido d) {
        var area = portal.area(conta, vinculo);
        if (!area.modulosLabs().contains("manutencao_temperaturas")) {
            throw new Falha(FORBIDDEN, "Rotina indisponível para este vínculo.");
        }
        var c = area.contexto();
        rotinas.validarUnidade(rotinas.unidades(c), d.unidade());
        var m = buscarMaquina(c.organizacaoId(), d.unidade(), id);

        db.sql("SELECT id FROM labs.interfaceamento_maquina WHERE id=? FOR UPDATE").param(id).query(UUID.class).single();
        if(d.requisicao()!=null) {
            var recibo=db.sql("""
                SELECT id lote_id,data_rotina,total_cq,total_pacientes,total_exames,cq_enviados,cq_grupo_id
                FROM labs.interfaceamento_lote WHERE id=? AND maquina_id=? AND conferido_por=?
                """).params(d.requisicao(),id,vinculo).query(ConfirmacaoResposta.class).optional();
            if(recibo.isPresent()) return recibo.get();
        }
        var pendentes = db.sql("""
            SELECT id, tipo, identificador, exame_codigo AS exame, valor, valor_texto,
                   unidade_medida, bandeira, recebido_em,txt_id,bloco,intermediario,material_escolhido,dia_escolhido,posicao,data_rotina
            FROM labs.interfaceamento_resultado
            WHERE organizacao_id=? AND unidade_id=? AND maquina_id=? AND status='PENDENTE'
            ORDER BY recebido_em ASC,txt_id,bloco,identificador,exame_codigo,id
            FOR UPDATE
            """).params(c.organizacaoId(), d.unidade(), id).query(LeituraPendente.class).list();

        exigir(!pendentes.isEmpty(), "Não há resultados pendentes para conferir.");

        var escolhas = d.escolhas() == null ? Map.<String, UUID>of() : d.escolhas();
        var mapaCq = d.mapeamentoCq() == null ? Map.<String, UUID>of() : d.mapeamentoCq();
        LocalDate dataRotina = d.dataRotina() != null ? d.dataRotina() : LocalDate.now();
        exigir(!dataRotina.isAfter(LocalDate.now()), "A data da rotina não pode ser futura.");

        var grupos = new LinkedHashMap<String, List<LeituraPendente>>();
        for (var p : pendentes) {
            String chave = p.chave();
            grupos.computeIfAbsent(chave, k -> new ArrayList<>()).add(p);
        }

        exigir(d.previa()!=null && d.previa().equals(new HashSet<>(pendentes.stream().map(LeituraPendente::id).toList())),
            "A fila mudou. Atualize e confira os resultados.");
        UUID loteId = d.requisicao()==null?UUID.randomUUID():d.requisicao();

        var materiaisEscolhidos=new HashMap<String,UUID>();
        boolean podeCq = d.enviarParaCq()
            && area.modulosLabs().contains("controle_qualidade")
            && area.permissoes().contains("registrar_cq");

        var destinos=podeCq?referenciasMaquina(id,dataRotina):List.<RefBio>of();
        Map<UUID, Qualidade.Referencia> refsById = new HashMap<>();
        if (podeCq) {
            for (var r : qualidade.referencias(conta, vinculo, d.unidade())) {
                if ("bioquimica".equals(r.area()) && r.conjunto() == null) {
                    refsById.put(r.id(), r);
                }
            }
        }

        UUID cqGrupoId = UUID.randomUUID();
        int totalCq = 0, totalExames = 0, cqEnviados = 0;
        var pacientesUnicos = new LinkedHashSet<String>();
        var resumoCq = new ArrayList<Map<String, Object>>();
        var resumoPacientesMap = new LinkedHashMap<String, List<Map<String, Object>>>();
        var descartados = new ArrayList<Map<String, Object>>();

        // Primeiro cria o lote para permitir referência de FK nos resultados
        db.sql("""
            INSERT INTO labs.interfaceamento_lote
              (id, maquina_id, organizacao_id, unidade_id, data_rotina, conferido_por)
            VALUES (?,?,?,?,?,?)
            """).params(loteId, m.id(), c.organizacaoId(), d.unidade(), dataRotina, vinculo).update();

        for (var entry : grupos.entrySet()) {
            String chave = entry.getKey();
            var lista = entry.getValue();
            if ("CQ".equals(lista.getFirst().tipo()) && (!podeCq || mapaCq.get(chave)==null)) continue;
            LeituraPendente escolhido;
            if (lista.size() == 1) {
                escolhido = lista.get(0);
            } else {
                UUID escolhidoId = escolhas.get(chave);
                exigir(escolhidoId != null,
                    "Selecione qual resultado deve passar para " + lista.get(0).identificador() + " · " + lista.get(0).exame() + ".");
                escolhido = lista.stream().filter(x -> x.id().equals(escolhidoId)).findFirst()
                    .orElseThrow(() -> new Falha(BAD_REQUEST, "Escolha inválida para " + chave + "."));
            }

            UUID cqRefId = null;
            UUID cqLeituraId = null;
            String cqRefNome = null;

            if ("CQ".equals(escolhido.tipo())) {
                totalCq++;
                UUID refId = mapaCq.get(chave);
                if (podeCq && refId != null) {
                    exigir(pendentes.stream().noneMatch(p->p.parcialDe(escolhido)),
                        "Revise o relatório intermediário pendente antes de confirmar "+escolhido.exame()+".");
                    var ref = refsById.get(refId);
                    exigir(ref != null, "Referência de Bioquímica indisponível para " + escolhido.exame() + ".");
                    exigir(!dataRotina.isBefore(ref.inicio()) && (ref.fim()==null || !dataRotina.isAfter(ref.fim())),
                        "A data da rotina está fora da vigência da referência " + ref.nome() + " (" + ref.nivel() + ").");
                    exigir(escolhido.diaEscolhido()==null || dataRotina.equals(escolhido.diaEscolhido()),
                        "A data deve coincidir com a primeira confirmação deste conjunto.");
                    exigir(candidatos(escolhido,destinos).stream().anyMatch(r->refId.equals(r.id())),
                        "Destino incompatível ou alterado. Confira código, unidade e material.");
                    UUID outro=materiaisEscolhidos.putIfAbsent(escolhido.conjunto(),ref.materialId());
                    exigir(outro==null || outro.equals(ref.materialId()),"Use um único material para o conjunto.");
                    if(outro==null) db.sql("""
                        UPDATE labs.interfaceamento_resultado SET material_escolhido=?,dia_escolhido=?
                        WHERE maquina_id=? AND txt_id=? AND bloco=? AND identificador=? AND tipo='CQ' AND status='PENDENTE'
                        """).params(ref.materialId(),dataRotina,id,escolhido.txtId(),escolhido.bloco(),escolhido.identificador()).update();
                    cqRefId = ref.id();
                    cqRefNome = ref.nome() + " · " + ref.nivel();
                    String nota = "Interfaceamento " + m.nome() + " (" + escolhido.identificador() + " · " + escolhido.exame() + ")";
                    if(!escolhido.bandeira().isBlank()) nota+=" · "+escolhido.bandeira();
                    if(nota.length()>240) nota=nota.substring(0,240);
                    cqLeituraId = qualidade.incorporarComGrupo(
                        c.organizacaoId(), d.unidade(), vinculo, ref,
                        new Qualidade.Entrada(dataRotina, "MIRA-"+escolhido.id(), escolhido.valor(), null, nota,
                            d.limites()==null?null:d.limites().get(chave),d.motivos()==null?null:d.motivos().get(chave),null),
                        cqGrupoId
                    );
                    cqEnviados++;
                }
                var itemMap = new LinkedHashMap<String, Object>();
                itemMap.put("identificador", escolhido.identificador());
                itemMap.put("exame", escolhido.exame());
                itemMap.put("valor", escolhido.valorTexto());
                itemMap.put("unidade", escolhido.unidadeMedida());
                itemMap.put("duplicatas", lista.size());
                itemMap.put("cqEnviado", cqLeituraId != null);
                itemMap.put("cqReferencia", cqRefNome == null ? "" : cqRefNome);
                resumoCq.add(itemMap);
            } else {
                pacientesUnicos.add(escolhido.identificador());
                totalExames++;
                var exMap = new LinkedHashMap<String, Object>();
                exMap.put("exame", escolhido.exame());
                exMap.put("valor", escolhido.valorTexto());
                exMap.put("unidade", escolhido.unidadeMedida());
                exMap.put("duplicatas", lista.size());
                resumoPacientesMap.computeIfAbsent(escolhido.identificador(), k -> new ArrayList<>()).add(exMap);
            }

            db.sql("""
                UPDATE labs.interfaceamento_resultado
                SET status='CONFERIDO', lote_conferencia_id=?, cq_referencia_id=?, cq_leitura_id=?
                WHERE id=?
                """).params(loteId, cqRefId, cqLeituraId, escolhido.id()).update();

            for (var item : lista) {
                if (!item.id().equals(escolhido.id())) {
                    db.sql("""
                        UPDATE labs.interfaceamento_resultado
                        SET status='DESCARTADO', lote_conferencia_id=?
                        WHERE id=?
                        """).params(loteId, item.id()).update();
                    var dMap = new LinkedHashMap<String, Object>();
                    dMap.put("tipo", item.tipo());
                    dMap.put("identificador", item.identificador());
                    dMap.put("exame", item.exame());
                    dMap.put("valor", item.valorTexto());
                    dMap.put("unidade", item.unidadeMedida());
                    descartados.add(dMap);
                }
            }
        }

        exigir(totalExames+cqEnviados>0,"Nenhum destino válido. Os resultados permanecem na fila.");
        var resumoPacientes = new ArrayList<Map<String, Object>>();
        for (var e : resumoPacientesMap.entrySet()) {
            resumoPacientes.add(Map.of("identificador", e.getKey(), "exames", e.getValue()));
        }

        var resumo = new LinkedHashMap<String, Object>();
        resumo.put("maquina", m.nome());
        resumo.put("localizacao", m.localizacao());
        resumo.put("cq", resumoCq);
        resumo.put("pacientes", resumoPacientes);
        resumo.put("descartados", descartados);

        String resumoJson;
        try {
            resumoJson = mapper.writeValueAsString(resumo);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }

        UUID grupoFinal = cqEnviados > 0 ? cqGrupoId : null;
        db.sql("""
            UPDATE labs.interfaceamento_lote
            SET total_cq=?, total_pacientes=?, total_exames=?, cq_enviados=?,
                cq_grupo_id=?, resumo=?::jsonb
            WHERE id=?
            """).params(totalCq, pacientesUnicos.size(), totalExames, cqEnviados, grupoFinal, resumoJson, loteId).update();

        return new ConfirmacaoResposta(loteId, dataRotina, totalCq, pacientesUnicos.size(),
            totalExames, cqEnviados, grupoFinal);
    }

    @GetMapping("/maquinas/{id}/historico")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<LoteResumo> historico(@AuthenticationPrincipal PortalCliente.Conta conta, @PathVariable UUID vinculo,
                                      @PathVariable UUID id, @RequestParam UUID unidade) {
        var c = rotinas.acesso(conta, vinculo, "equipamentos");
        rotinas.validarUnidade(rotinas.unidades(c), unidade);
        buscarMaquina(c.organizacaoId(), unidade, id);
        return db.sql("""
            SELECT l.id, l.data_rotina, l.total_cq, l.total_pacientes, l.total_exames,
                   l.cq_enviados, l.cq_grupo_id, p.identidade AS conferido_por, l.conferido_em
            FROM labs.interfaceamento_lote l
            JOIN admin.vinculo v ON v.id=l.conferido_por AND v.organizacao_id=l.organizacao_id
            JOIN admin.pessoa p ON p.id=v.pessoa_id
            WHERE l.organizacao_id=? AND l.unidade_id=? AND l.maquina_id=?
            ORDER BY l.conferido_em DESC LIMIT 200
            """).params(c.organizacaoId(), unidade, id).query(LoteResumo.class).list();
    }

    @GetMapping("/maquinas/{id}/historico/{loteId}")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LoteDetalhe detalheLote(@AuthenticationPrincipal PortalCliente.Conta conta, @PathVariable UUID vinculo,
                                   @PathVariable UUID id, @PathVariable UUID loteId, @RequestParam UUID unidade) {
        var c = rotinas.acesso(conta, vinculo, "equipamentos");
        rotinas.validarUnidade(rotinas.unidades(c), unidade);
        buscarMaquina(c.organizacaoId(), unidade, id);

        record Row(UUID id, LocalDate dataRotina, int totalCq, int totalPacientes, int totalExames,
                   int cqEnviados, UUID cqGrupoId, String conferidoPor, OffsetDateTime conferidoEm,
                   String resumoJson) {}

        var row = db.sql("""
            SELECT l.id, l.data_rotina, l.total_cq, l.total_pacientes, l.total_exames,
                   l.cq_enviados, l.cq_grupo_id, p.identidade AS conferido_por, l.conferido_em,
                   l.resumo::text AS resumo_json
            FROM labs.interfaceamento_lote l
            JOIN admin.vinculo v ON v.id=l.conferido_por AND v.organizacao_id=l.organizacao_id
            JOIN admin.pessoa p ON p.id=v.pessoa_id
            WHERE l.organizacao_id=? AND l.unidade_id=? AND l.maquina_id=? AND l.id=?
            """).params(c.organizacaoId(), unidade, id, loteId).query(Row.class).optional()
            .orElseThrow(() -> new Falha(NOT_FOUND, "Lote não encontrado no histórico."));

        Map<String, Object> resumo;
        try {
            resumo = mapper.readValue(row.resumoJson(), new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            resumo = Map.of();
        }
        return new LoteDetalhe(
            new LoteResumo(row.id(), row.dataRotina(), row.totalCq(), row.totalPacientes(),
                row.totalExames(), row.cqEnviados(), row.cqGrupoId(), row.conferidoPor(), row.conferidoEm()),
            resumo
        );
    }

    @PostMapping("/maquinas/{id}/configuracao")
    @Transactional
    public Map<String, Object> configurar(@AuthenticationPrincipal PortalCliente.Conta conta,
                                          @PathVariable UUID vinculo, @PathVariable UUID id,
                                          @RequestBody ConfigPedido d) {
        var c = rotinas.acesso(conta, vinculo, "equipamentos");
        rotinas.validarUnidade(rotinas.unidades(c), d.unidade());
        var atual = buscarMaquina(c.organizacaoId(), d.unidade(), id);

        String nome = d.nome() != null ? texto(d.nome(), 100) : atual.nome();
        String localizacao = d.localizacao() != null ? opcional(d.localizacao(), 128) : atual.localizacao();
        String porta = d.portaSerial() != null ? texto(d.portaSerial(), 40) : atual.portaSerial();
        int baud = d.baudRate() != null ? d.baudRate() : atual.baudRate();
        int dataBits = d.dataBits() != null ? d.dataBits() : atual.dataBits();
        String paridade = d.paridade() != null ? texto(d.paridade(), 12).toUpperCase(Locale.ROOT) : atual.paridade();
        int stopBits = d.stopBits() != null ? d.stopBits() : atual.stopBits();
        int timeout = d.timeoutBlocoMs() != null ? d.timeoutBlocoMs() : atual.timeoutBlocoMs();

        exigir(baud >= 300 && baud <= 115200, "Baud rate inválido.");
        exigir(dataBits == 7 || dataBits == 8, "Data bits deve ser 7 ou 8.");
        exigir(PARIDADES.contains(paridade), "Paridade inválida.");
        exigir(stopBits == 1 || stopBits == 2, "Stop bits deve ser 1 ou 2.");
        exigir(timeout >= 200 && timeout <= 30000, "Timeout deve ficar entre 200 ms e 30000 ms.");

        String mapaJson = atual.mapeamentoJson();
        if (d.mapeamentoExames() != null) {
            var limpo = new LinkedHashMap<String, String>();
            for (var e : d.mapeamentoExames().entrySet()) {
                if (e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null && !e.getValue().isBlank()) {
                    limpo.put(texto(e.getKey(), 40).toUpperCase(Locale.ROOT), texto(e.getValue(), 80));
                }
            }
            try {
                mapaJson = mapper.writeValueAsString(limpo);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        String novoToken = null;
        if (d.rotacionarToken()) {
            novoToken = gerarToken();
            String hash = sha256(novoToken);
            String prefixo = novoToken.substring(0, 14) + "…";
            db.sql("""
                UPDATE labs.interfaceamento_maquina
                SET nome=?, localizacao=?, porta_serial=?, baud_rate=?, data_bits=?, paridade=?,
                    stop_bits=?, timeout_bloco_ms=?, mapeamento_exames=?::jsonb,
                    token_hash=?, token_prefixo=?, atualizado_em=now()
                WHERE id=? AND organizacao_id=? AND unidade_id=?
                """).params(nome, localizacao, porta, baud, dataBits, paridade, stopBits, timeout,
                    mapaJson, hash, prefixo, id, c.organizacaoId(), d.unidade()).update();
        } else {
            db.sql("""
                UPDATE labs.interfaceamento_maquina
                SET nome=?, localizacao=?, porta_serial=?, baud_rate=?, data_bits=?, paridade=?,
                    stop_bits=?, timeout_bloco_ms=?, mapeamento_exames=?::jsonb, atualizado_em=now()
                WHERE id=? AND organizacao_id=? AND unidade_id=?
                """).params(nome, localizacao, porta, baud, dataBits, paridade, stopBits, timeout,
                    mapaJson, id, c.organizacaoId(), d.unidade()).update();
        }

        var resp = new LinkedHashMap<String, Object>();
        resp.put("ok", true);
        if (novoToken != null) resp.put("token", novoToken);
        return resp;
    }

    /**
     * PDF ultra-enxuto dos resultados de pacientes conferidos, em 2 colunas A4 com margens mínimas,
     * projetado para economizar folha na digitação manual no CompuLab (Performática).
     */
    @GetMapping("/maquinas/{id}/lotes/{loteId}/pdf")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ResponseEntity<byte[]> pdfPacientes(@AuthenticationPrincipal PortalCliente.Conta conta,
                                               @PathVariable UUID vinculo, @PathVariable UUID id,
                                               @PathVariable UUID loteId, @RequestParam UUID unidade,
                                               @RequestParam(defaultValue = "false") boolean imprimir) {
        var detalhe = detalheLote(conta, vinculo, id, loteId, unidade);
        var lote = detalhe.lote();
        @SuppressWarnings("unchecked")
        var pacientes = (List<Map<String, Object>>) detalhe.resumo().getOrDefault("pacientes", List.of());
        String maquinaNome = String.valueOf(detalhe.resumo().getOrDefault("maquina", "COBAS MIRA"));

        try (var out = new ByteArrayOutputStream()) {
            var doc = new Document(PageSize.A4, 18, 18, 18, 18);
            PdfWriter.getInstance(doc, out);
            doc.open();

            var fTitle = new Font(Font.HELVETICA, 9.5f, Font.BOLD, Color.BLACK);
            var fMeta = new Font(Font.HELVETICA, 7.5f, Font.NORMAL, new Color(60, 60, 60));
            var fPac = new Font(Font.HELVETICA, 8.2f, Font.BOLD, Color.BLACK);
            var fEx = new Font(Font.HELVETICA, 7.8f, Font.NORMAL, Color.BLACK);

            var head = new Paragraph(
                maquinaNome + " · Resultados de Pacientes (CompuLab) · " + lote.dataRotina().format(DATA_BR),
                fTitle);
            head.setSpacingAfter(2);
            doc.add(head);

            var sub = new Paragraph(
                "Conferido por: " + lote.conferidoPor() + " em " + lote.conferidoEm().format(HORA_BR)
                + " · Pacientes: " + lote.totalPacientes() + " · Exames: " + lote.totalExames(),
                fMeta);
            sub.setSpacingAfter(6);
            doc.add(sub);

            if (pacientes.isEmpty()) {
                doc.add(new Paragraph("Nenhum resultado de paciente neste lote.", fEx));
            } else {
                var table = new PdfPTable(2);
                table.setWidthPercentage(100);
                table.setWidths(new float[]{1f, 1f});

                for (var pac : pacientes) {
                    String pid = String.valueOf(pac.getOrDefault("identificador", ""));
                    @SuppressWarnings("unchecked")
                    var exames = (List<Map<String, Object>>) pac.getOrDefault("exames", List.of());
                    var sb = new StringBuilder();
                    for (int i = 0; i < exames.size(); i++) {
                        if (i > 0) sb.append("   |   ");
                        var ex = exames.get(i);
                        sb.append(ex.get("exame")).append(": ").append(ex.get("valor"));
                        String un = String.valueOf(ex.getOrDefault("unidade", "")).strip();
                        if (!un.isEmpty()) sb.append(' ').append(un);
                    }
                    var cell = new PdfPCell();
                    cell.setPadding(4f);
                    cell.setBorderColor(new Color(180, 180, 180));
                    cell.setBorderWidth(0.5f);
                    var p = new Paragraph();
                    p.setLeading(10f);
                    p.add(new Phrase(pid + "\n", fPac));
                    p.add(new Phrase(sb.toString(), fEx));
                    cell.addElement(p);
                    table.addCell(cell);
                }
                if (pacientes.size() % 2 != 0) {
                    var empty = new PdfPCell(new Phrase(""));
                    empty.setBorder(Rectangle.NO_BORDER);
                    table.addCell(empty);
                }
                doc.add(table);
            }
            doc.close();

            String dispo = (imprimir ? "inline" : "attachment")
                + "; filename=pacientes-cobas-" + lote.dataRotina() + ".pdf";
            return ResponseEntity.ok()
                .header("Content-Type", "application/pdf")
                .header("Content-Disposition", dispo)
                .body(out.toByteArray());
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao gerar PDF enxuto.", e);
        }
    }

    /**
     * Gera o aplicativo coletor local (Python ou lançador Windows .bat) pré-configurado
     * para rodar continuamente no computador conectado ao COBAS MIRA via RS-232.
     */
    @GetMapping("/maquinas/{id}/coletor")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ResponseEntity<byte[]> baixarColetor(@AuthenticationPrincipal PortalCliente.Conta conta,
                                                @PathVariable UUID vinculo, @PathVariable UUID id,
                                                @RequestParam UUID unidade,
                                                @RequestParam(defaultValue = "py") String formato,
                                                @RequestParam(required = false) String token,
                                                HttpServletRequest req) {
        var c = rotinas.acesso(conta, vinculo, "equipamentos");
        rotinas.validarUnidade(rotinas.unidades(c), unidade);
        var m = buscarMaquina(c.organizacaoId(), unidade, id);

        String proto = req.getHeader("X-Forwarded-Proto");
        if (proto == null || proto.isBlank()) proto = req.getScheme();
        String host = req.getServerName();
        int port = req.getServerPort();
        String baseUrl = proto + "://" + host
            + (("http".equals(proto) && port == 80) || ("https".equals(proto) && port == 443) ? "" : ":" + port);

        String slug = normalizar(m.nome()).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
        if (slug.isBlank()) slug = "cobas_mira";
        String tokenVal = (token != null && !token.isBlank()) ? token.strip() : "COLE_AQUI_O_TOKEN_DA_MAQUINA";

        if ("bat".equalsIgnoreCase(formato)) {
            String bat = """
                @echo off
                title Hexxon Coletor - %s
                echo =====================================================
                echo   Hexxon Labs · Coletor Local (%s)
                echo   Porta: %s · %d bps · %d%s%d
                echo =====================================================
                where python >nul 2>nul
                if errorlevel 1 (
                  echo [ERRO] Python 3 nao encontrado. Instale em https://www.python.org/downloads/
                  pause
                  exit /b 1
                )
                python -c "import serial" >nul 2>nul
                if errorlevel 1 (
                  echo Instalando dependencia pyserial...
                  pip install pyserial
                )
                echo Iniciando transmissao continua para %s ...
                python "%%~dp0hexxon_coletor_%s.py"
                pause
                """.formatted(m.nome(), m.nome(), m.portaSerial(), m.baudRate(),
                    m.dataBits(), m.paridade().substring(0, 1), m.stopBits(), baseUrl, slug);
            return ResponseEntity.ok()
                .header("Content-Type", "text/plain; charset=UTF-8")
                .header("Content-Disposition", "attachment; filename=iniciar_coletor_" + slug + ".bat")
                .body(bat.getBytes(StandardCharsets.UTF_8));
        }

        String py = """
            #!/usr/bin/env python3
            \"\"\"
            Hexxon Labs - Coletor Local COBAS MIRA (%s)
            Mantém leitura contínua da porta serial RS-232 e envia os blocos TXT
            automaticamente para o servidor Hexxon Labs, com fila offline e heartbeat.

            Requisitos: Python 3.9+ e pyserial (pip install pyserial)
            Uso normal (serial): python hexxon_coletor_%s.py
            Uso por pasta TXT:   python hexxon_coletor_%s.py --pasta C:\\cobas\\saida
            \"\"\"
            import argparse
            import json
            import os
            import pathlib
            import sys
            import threading
            import time
            import urllib.request
            import urllib.error

            SERVER_URL = %s
            MACHINE_TOKEN = %s
            SERIAL_PORT = %s
            BAUD_RATE = %d
            DATA_BITS = %d
            PARITY = %s
            STOP_BITS = %d
            BLOCK_TIMEOUT_SEC = %.3f
            HEARTBEAT_SEC = 30
            QUEUE_DIR = pathlib.Path(__file__).resolve().parent / "fila_pendente_%s"

            def http_post(path, payload):
                url = SERVER_URL.rstrip("/") + path
                data = json.dumps(payload).encode("utf-8")
                req = urllib.request.Request(
                    url, data=data, method="POST",
                    headers={
                        "Content-Type": "application/json; charset=utf-8",
                        "Authorization": "Bearer " + MACHINE_TOKEN,
                        "User-Agent": "Hexxon-Coletor-COBAS/1.0",
                    },
                )
                with urllib.request.urlopen(req, timeout=15) as resp:
                    return resp.status, resp.read().decode("utf-8", errors="replace")

            def enviar_ou_enfileirar(conteudo):
                if not conteudo or not conteudo.strip():
                    return
                try:
                    status, body = http_post("/api/coletor/cobas/txt", {"conteudo": conteudo})
                    print(f"[OK {status}] Bloco enviado ({len(conteudo)} bytes): {body}")
                except Exception as exc:
                    QUEUE_DIR.mkdir(parents=True, exist_ok=True)
                    arq = QUEUE_DIR / f"bloco_{int(time.time() * 1000)}.txt"
                    arq.write_text(conteudo, encoding="utf-8")
                    print(f"[OFFLINE] Falha ao enviar ({exc}). Salvo em {arq.name} para reenvio.")

            def drenar_fila():
                if not QUEUE_DIR.exists():
                    return
                for arq in sorted(QUEUE_DIR.glob("*.txt")):
                    try:
                        conteudo = arq.read_text(encoding="utf-8", errors="replace")
                        http_post("/api/coletor/cobas/txt", {"conteudo": conteudo})
                        arq.unlink(missing_ok=True)
                        print(f"[REENVIO OK] {arq.name}")
                    except Exception:
                        break

            def loop_heartbeat():
                while True:
                    try:
                        http_post("/api/coletor/cobas/heartbeat", {"porta": SERIAL_PORT})
                        drenar_fila()
                    except Exception as exc:
                        print(f"[HEARTBEAT] Aguardando servidor: {exc}")
                    time.sleep(HEARTBEAT_SEC)

            def modo_pasta(pasta):
                origem = pathlib.Path(pasta)
                enviados = origem / "enviados"
                enviados.mkdir(parents=True, exist_ok=True)
                print(f"[PASTA] Monitorando {origem} ...")
                while True:
                    for arq in sorted(origem.glob("*.txt")):
                        conteudo = arq.read_text(encoding="utf-8", errors="replace")
                        enviar_ou_enfileirar(conteudo)
                        arq.rename(enviados / f"{int(time.time())}_{arq.name}")
                    time.sleep(2)

            def modo_serial():
                try:
                    import serial
                except ImportError:
                    print("[ERRO] Instale pyserial: pip install pyserial")
                    sys.exit(1)
                par_map = {"NONE": serial.PARITY_NONE, "EVEN": serial.PARITY_EVEN, "ODD": serial.PARITY_ODD}
                print(f"[SERIAL] Conectando em {SERIAL_PORT} ({BAUD_RATE} {DATA_BITS}{PARITY[0]}{STOP_BITS}) ...")
                while True:
                    try:
                        with serial.Serial(
                            port=SERIAL_PORT, baudrate=BAUD_RATE, bytesize=DATA_BITS,
                            parity=par_map.get(PARITY, serial.PARITY_EVEN),
                            stopbits=STOP_BITS, timeout=0.25,
                        ) as ser:
                            print(f"[CONECTADO] Lendo dados do COBAS MIRA em {SERIAL_PORT}...")
                            buf = bytearray()
                            ultimo = 0.0
                            while True:
                                chunk = ser.read(4096)
                                if chunk:
                                    buf.extend(chunk)
                                    ultimo = time.monotonic()
                                    if b"\\x04" in chunk:
                                        texto = buf.decode("latin-1", errors="replace")
                                        buf.clear()
                                        enviar_ou_enfileirar(texto)
                                elif buf and (time.monotonic() - ultimo) >= BLOCK_TIMEOUT_SEC:
                                    texto = buf.decode("latin-1", errors="replace")
                                    buf.clear()
                                    enviar_ou_enfileirar(texto)
                    except Exception as exc:
                        print(f"[SERIAL] Reconectando em 5s ({exc})...")
                        time.sleep(5)

            if __name__ == "__main__":
                parser = argparse.ArgumentParser(description="Hexxon Labs Coletor COBAS MIRA")
                parser.add_argument("--pasta", help="Monitorar pasta de arquivos .txt em vez de RS-232")
                args = parser.parse_args()
                if MACHINE_TOKEN.startswith("COLE_AQUI"):
                    print("[AVISO] Configure o MACHINE_TOKEN antes de executar em produção.")
                threading.Thread(target=loop_heartbeat, daemon=True).start()
                if args.pasta:
                    modo_pasta(args.pasta)
                else:
                    modo_serial()
            """.formatted(
                m.nome(), slug, slug,
                quotePy(baseUrl), quotePy(tokenVal), quotePy(m.portaSerial()),
                m.baudRate(), m.dataBits(), quotePy(m.paridade()), m.stopBits(),
                m.timeoutBlocoMs() / 1000.0, slug
            );

        return ResponseEntity.ok()
            .header("Content-Type", "text/x-python; charset=UTF-8")
            .header("Content-Disposition", "attachment; filename=hexxon_coletor_" + slug + ".py")
            .body(py.getBytes(StandardCharsets.UTF_8));
    }

    private static String quotePy(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String exemploCobasMira() {
        return """
            00 COBAS MIRA %s
            01 PRO IN N1
            10 GLU 98.4 mg/dL
            10 GLU 99.2 mg/dL
            10 COL 184.0 mg/dL
            10 URE 36.2 mg/dL
            01 PRO IN N2
            10 GLU 248.5 mg/dL
            01 PRO EX PNCQ-01
            10 GLU 112.0 mg/dL
            10 COL 205.0 mg/dL
            01 PAC 1042 - MARIA APARECIDA
            10 GLU 91.0 mg/dL
            10 COL 196.0 mg/dL
            10 TGL 142.0 mg/dL
            10 CRE *** ERR
            01 PAC 1043 - JOSE CARLOS
            10 GLU 108.0 mg/dL
            10 GLU 112.5 mg/dL
            10 URE 41.0 mg/dL
            10 TGO 29.0 U/L E04
            10 TGP 32.0 U/L
            01 PAC 1044 - ANA PAULA
            10 COL 172.0 mg/dL
            10 HDL 58.0 mg/dL
            """.formatted(LocalDate.now());
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<Map<String, String>> repetido() {
        return ResponseEntity.status(CONFLICT).body(Map.of("erro", "Já existe uma máquina com esse nome nesta unidade."));
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String, String>> erro(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro", f.getMessage()));
    }
}
