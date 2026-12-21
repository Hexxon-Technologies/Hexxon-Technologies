package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.Image;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import static br.com.hexxon.admin.RotinasLabs.texto;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/recepcao")
class Recepcao {
    private static final Set<String> MODOS_WHATS=Set.of("COEXISTENCE","CLOUD_API","DESATIVADO");
    private static final Set<Integer> INTERVALOS=Set.of(10,15,20,30,60);
    private static final Set<String> MODALIDADES=Set.of("PARTICULAR","CONVENIO","SUS");
    private static final Set<String> SEXOS=Set.of("","M","F");
    private static final Set<String> CATEGORIAS_ANEXO=Set.of("REQUISICAO","CARTEIRINHA","CARTAO_SUS","DOCUMENTO","OUTRO");
    private static final Set<String> LEGIBILIDADES=Set.of("NAO_AVALIADA","LEGIVEL","DUVIDOSA","ILEGIVEL");
    private static final Set<String> TIPOS_FOTO=Set.of("image/jpeg","image/png","image/webp");
    private static final int MAX_FOTO_BYTES=3*1024*1024;
    private static final int MAX_AUDIO_BYTES=10*1024*1024;
    private static final DateTimeFormatter DATA_FMT=DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter HORA_FMT=DateTimeFormatter.ofPattern("HH:mm");

    private final PortalCliente portal;
    private final RotinasLabs rotinas;
    private final JdbcClient db;
    private final ObjectMapper json;
    private final RecepcaoIA ia;
    private final WhatsAppCliente whatsApp;
    private final Institucional institucional;

    Recepcao(PortalCliente portal,RotinasLabs rotinas,JdbcClient db,ObjectMapper json,
             RecepcaoIA ia,WhatsAppCliente whatsApp,Institucional institucional) {
        this.portal=portal;
        this.rotinas=rotinas;
        this.db=db;
        this.json=json;
        this.ia=ia;
        this.whatsApp=whatsApp;
        this.institucional=institucional;
    }

    record Config(boolean iaAtiva,String modoWhatsapp,LocalTime expedienteInicio,LocalTime expedienteFim,
                  String diasExpediente,LocalTime agendaInicio,LocalTime agendaFim,int intervaloMinutos,
                  int vagasPorHorario,boolean coletaDomiciliarAtiva,String portalResultadosUrl,
                  String conveniosAceitos,String conveniosBloqueados,String mensagemBloqueioConvenio,
                  String mensagemBoasVindas,int pausaIaHoras,String whatsappPhoneNumberId,
                  String whatsappWabaId,String whatsappNumeroExibicao,boolean whatsappVerificado,
                  String openaiModeloChat,String openaiModeloVisao,String openaiModeloAudio,long revisao) {}

    record IntegracaoStatus(boolean openaiConfigurada,boolean whatsappTokenConfigurado,
                            boolean whatsappAppSecretConfigurado,boolean whatsappVerifyTokenConfigurado,
                            String webhookCaminho) {}

    record PrecoExame(UUID id,String codigo,String nome,String sinonimos,long precoCentavos,
                      Integer jejumHoras,String preparo,boolean ativo,long revisao) {}

    record HorarioSlot(String hora,int vagasTotal,int ocupadas,int livres) {}

    record AnexoResumo(UUID id,String categoria,String nome,String tipo,String legibilidade,OffsetDateTime criadoEm) {}

    record ExameItem(String nome,String codigo,Long precoCentavos,String confiancaIa,String preparo) {}

    record MarcacaoResumo(UUID id,UUID conversaId,String status,String modalidade,String convenioNome,
                          String carteiraNumero,String carteiraValidade,String guiaNumero,String guiaAutorizacao,
                          LocalDate dataAgendada,LocalTime horaAgendada,boolean coletaDomiciliar,boolean urgente,
                          String pacienteNome,String nomeSocial,String cpf,LocalDate dataNascimento,String sexoBiologico,
                          String nomeMae,String responsavel,String rgNumero,String rgEmissor,String cns,
                          String racaCor,String etnia,String celular,boolean viaWhatsapp,String email,
                          String enviarLaudoPor,String cep,String endereco,String numero,String complemento,
                          String bairro,String cidade,String uf,String codIbge,String medicoNome,String medicoCrm,
                          String solicitante,LocalDate dataRequisicao,String cid,List<ExameItem> exames,
                          Long orcamentoEstimadoCentavos,Map<String,Object> triagem,OffsetDateTime aceiteLgpdEm,
                          String digitandoPorNome,String registroCompulab,String lancadoPorNome,OffsetDateTime lancadoEm,
                          String motivoCancelamento,long revisao,OffsetDateTime criadoEm,List<AnexoResumo> anexos) {}

    record ConversaItem(UUID id,String canal,String telefone,String contatoNome,String modo,
                        String motivoTransferencia,String atendenteNome,int naoLidas,
                        OffsetDateTime ultimaMensagemEm,String ultimaPrevia,long revisao,
                        Map<String,Object> rascunho,UUID marcacaoId,OffsetDateTime pausadaAte,int totalAnexosRascunho) {}

    record MensagemItem(long id,String direcao,String origem,String autorNome,String tipo,
                        String conteudo,OffsetDateTime instante) {}

    record Contadores(long pendentes,long aguardandoComplemento,long emDigitacao,
                      long lancadosHoje,long aguardandoHumano,long naoLidas) {}

    record Painel(List<RotinasLabs.Unidade> unidades,UUID unidade,LocalDate hoje,LocalDate dataAgenda,
                  boolean podeConfigurar,Config config,IntegracaoStatus integracao,Contadores contadores,
                  List<HorarioSlot> agendaDia,List<MarcacaoResumo> marcacoes,
                  List<ConversaItem> conversas,List<PrecoExame> precos) {}

    record PedidoConfig(UUID unidade,Long revisao,Boolean iaAtiva,String modoWhatsapp,
                        LocalTime expedienteInicio,LocalTime expedienteFim,String diasExpediente,
                        LocalTime agendaInicio,LocalTime agendaFim,Integer intervaloMinutos,
                        Integer vagasPorHorario,Boolean coletaDomiciliarAtiva,String portalResultadosUrl,
                        String conveniosAceitos,String conveniosBloqueados,String mensagemBloqueioConvenio,
                        String mensagemBoasVindas,Integer pausaIaHoras,String whatsappPhoneNumberId,
                        String whatsappWabaId,String whatsappNumeroExibicao,Boolean whatsappVerificado,
                        String openaiModeloChat,String openaiModeloVisao,String openaiModeloAudio) {}

    record PedidoPreco(String acao,UUID envio,UUID unidade,UUID id,Long revisao,String codigo,String nome,
                       String sinonimos,Long precoCentavos,Integer jejumHoras,String preparo,String csv) {}

    record AnexoEntrada(String categoria,String nome,String tipo,String base64,String legibilidade) {}

    record AudioEntrada(String nome,String tipo,String base64) {}

    record PedidoMarcacao(String acao,UUID envio,UUID unidade,UUID id,Long revisao,UUID conversaId,
                          String modalidade,String convenioNome,String carteiraNumero,String carteiraValidade,
                          String guiaNumero,String guiaAutorizacao,LocalDate dataAgendada,LocalTime horaAgendada,
                          Boolean coletaDomiciliar,Boolean urgente,String pacienteNome,String nomeSocial,
                          String cpf,LocalDate dataNascimento,String sexoBiologico,String nomeMae,
                          String responsavel,String rgNumero,String rgEmissor,String cns,
                          String racaCor,String etnia,String celular,Boolean viaWhatsapp,String email,
                          String enviarLaudoPor,String cep,String endereco,String numero,String complemento,
                          String bairro,String cidade,String uf,String codIbge,String medicoNome,String medicoCrm,
                          String solicitante,LocalDate dataRequisicao,String cid,List<ExameItem> exames,
                          Long orcamentoEstimadoCentavos,Map<String,Object> triagem,Boolean aceiteLgpd,
                          String registroCompulab,String mensagemPaciente,String motivo,
                          List<AnexoEntrada> anexos) {}

    record PedidoAnexo(UUID unidade,String categoria,String nome,String tipo,String base64,String legibilidade) {}

    record PedidoConversa(String acao,UUID unidade,UUID id,Long revisao,String telefone,
                          String contatoNome,String conteudo,String motivo,
                          AnexoEntrada anexo,AudioEntrada audio) {}

    record RespostaConversa(UUID id,String modo,String respostaIa,long revisao,
                            UUID marcacaoId,String transcricao,boolean usouOpenAi) {}

    private record FotoValidada(String categoria,String tipo,String nome,String legibilidade,byte[] dados) {}
    private record UnidadeAlvo(UUID organizacaoId,UUID unidadeId) {}

    private static void exigir(boolean ok,String msg) {
        if (!ok) throw new Falha(BAD_REQUEST,msg);
    }

    private static String opcional(String v,int max) {
        return v==null || v.isBlank() ? "" : texto(v,max);
    }

    private PortalCliente.Contexto autorizar(PortalCliente.Conta conta,UUID vinculo,UUID unidade,boolean exigeAdmin) {
        var area=portal.area(conta,vinculo);
        if (!area.labsDisponivel() || !area.modulosLabs().contains("recepcao_resultados"))
            throw new Falha(FORBIDDEN,"Módulo de recepção indisponível para este vínculo.");
        var c=area.contexto();
        if (exigeAdmin && !"administrador".equals(c.papel()))
            throw new Falha(FORBIDDEN,"Esta configuração exige perfil de administrador.");
        if (unidade!=null) rotinas.validarUnidade(rotinas.unidades(c),unidade);
        return c;
    }

    private UUID resolverUnidade(PortalCliente.Contexto c,UUID unidade) {
        var permitidas=rotinas.unidades(c);
        if (unidade==null && !permitidas.isEmpty()) unidade=permitidas.get(0).id();
        rotinas.validarUnidade(permitidas,unidade);
        return unidade;
    }

    private Config carregarConfig(UUID org,UUID unidade) {
        return db.sql("""
            SELECT ia_ativa,modo_whatsapp,expediente_inicio,expediente_fim,dias_expediente,
                   agenda_inicio,agenda_fim,intervalo_minutos,vagas_por_horario,coleta_domiciliar_ativa,
                   portal_resultados_url,convenios_aceitos,convenios_bloqueados,
                   mensagem_bloqueio_convenio,mensagem_boas_vindas,pausa_ia_horas,
                   whatsapp_phone_number_id,whatsapp_waba_id,whatsapp_numero_exibicao,whatsapp_verificado,
                   openai_modelo_chat,openai_modelo_visao,openai_modelo_audio,revisao
            FROM labs.recepcao_config WHERE organizacao_id=? AND unidade_id=?
            """).params(org,unidade).query(Config.class).optional()
            .orElse(new Config(true,"COEXISTENCE",LocalTime.of(7,0),LocalTime.of(17,0),
                "1,2,3,4,5,6",LocalTime.of(7,0),LocalTime.of(11,30),15,3,true,
                "","Particular, SUS","",
                "No momento não atendemos este convênio. Podemos enviar seu orçamento particular!",
                "Olá! Sou a assistente virtual da recepção. Como posso ajudar com seus exames hoje?",
                12,"","","",false,"gpt-4.1-mini","gpt-4.1","gpt-4o-mini-transcribe",0));
    }

    private List<HorarioSlot> calcularAgenda(UUID org,UUID unidade,LocalDate data,Config cfg) {
        record Ocupado(LocalTime hora,int qtd) {}
        var mapa=new HashMap<LocalTime,Integer>();
        for (var o : db.sql("""
            SELECT hora_agendada AS hora, count(*)::int AS qtd FROM labs.recepcao_marcacao
            WHERE organizacao_id=? AND unidade_id=? AND data_agendada=? AND status<>'CANCELADO'
            GROUP BY hora_agendada
            """).params(org,unidade,data).query(Ocupado.class).list()) {
            mapa.put(o.hora(),o.qtd());
        }
        var slots=new ArrayList<HorarioSlot>();
        LocalTime atual=cfg.agendaInicio();
        while (!atual.isAfter(cfg.agendaFim())) {
            int ocup=mapa.getOrDefault(atual,0);
            int livres=Math.max(0,cfg.vagasPorHorario()-ocup);
            slots.add(new HorarioSlot(atual.format(HORA_FMT),cfg.vagasPorHorario(),ocup,livres));
            LocalTime prox=atual.plusMinutes(cfg.intervaloMinutos());
            if (!prox.isAfter(atual)) break;
            atual=prox;
        }
        return slots;
    }

    private void registrarEvento(UUID org,UUID unidade,UUID vinculo,String entidade,UUID objetoId,
                                 String acao,Long revisao,String nota) {
        String acaoLimpa=acao.length()>80 ? acao.substring(0,80) : acao;
        db.sql("""
            INSERT INTO labs.recepcao_evento(organizacao_id,unidade_id,vinculo_id,entidade,objeto_id,acao,revisao,nota)
            VALUES (?,?,?,?,?,?,?,?)
            """).params(org,unidade,vinculo,entidade,objetoId,acaoLimpa,revisao,opcional(nota,300)).update();
    }

    private static FotoValidada validarAnexo(AnexoEntrada entrada) {
        exigir(entrada!=null,"Envie a imagem do documento.");
        String cat=opcional(entrada.categoria(),24).toUpperCase(Locale.ROOT);
        if (cat.isEmpty()) cat="REQUISICAO";
        exigir(CATEGORIAS_ANEXO.contains(cat),"Categoria de anexo inválida.");
        String leg=opcional(entrada.legibilidade(),20).toUpperCase(Locale.ROOT);
        if (leg.isEmpty()) leg="NAO_AVALIADA";
        exigir(LEGIBILIDADES.contains(leg),"Legibilidade inválida.");
        String tipo=texto(entrada.tipo(),32).toLowerCase(Locale.ROOT);
        exigir(TIPOS_FOTO.contains(tipo),"Envie imagens nos formatos JPEG, PNG ou WebP.");
        String nome=opcional(entrada.nome(),160);
        if (nome.isEmpty()) nome=cat.toLowerCase(Locale.ROOT)+"."+tipo.substring(tipo.indexOf('/')+1);
        exigir(entrada.base64()!=null && !entrada.base64().isBlank(),"Imagem vazia.");
        String b64=entrada.base64().strip();
        int comma=b64.indexOf(',');
        if (comma>=0) b64=b64.substring(comma+1);
        exigir(b64.length()<=MAX_FOTO_BYTES*2,"A imagem excede o limite de 3 MB.");
        byte[] bytes;
        try {
            bytes=Base64.getDecoder().decode(b64);
        } catch (IllegalArgumentException e) {
            throw new Falha(BAD_REQUEST,"Imagem inválida.");
        }
        exigir(bytes.length>0 && bytes.length<=MAX_FOTO_BYTES,"A imagem excede o limite de 3 MB.");
        exigir(assinaturaValida(tipo,bytes),"O arquivo enviado não corresponde ao formato de imagem declarado.");
        return new FotoValidada(cat,tipo,nome,leg,bytes);
    }

    private static byte[] decodificarAudio(AudioEntrada audio) {
        if (audio==null || audio.base64()==null || audio.base64().isBlank()) return null;
        String b64=audio.base64().strip();
        int comma=b64.indexOf(',');
        if (comma>=0) b64=b64.substring(comma+1);
        exigir(b64.length()<=MAX_AUDIO_BYTES*2,"Áudio excede o limite de 10 MB.");
        try {
            byte[] bytes=Base64.getDecoder().decode(b64);
            exigir(bytes.length>0 && bytes.length<=MAX_AUDIO_BYTES,"Áudio inválido ou acima de 10 MB.");
            return bytes;
        } catch (IllegalArgumentException e) {
            throw new Falha(BAD_REQUEST,"Áudio inválido.");
        }
    }

    private static boolean assinaturaValida(String tipo,byte[] b) {
        if ("image/jpeg".equals(tipo))
            return b.length>=3 && (b[0]&0xFF)==0xFF && (b[1]&0xFF)==0xD8 && (b[2]&0xFF)==0xFF;
        if ("image/png".equals(tipo))
            return b.length>=8 && (b[0]&0xFF)==0x89 && b[1]=='P' && b[2]=='N' && b[3]=='G';
        if ("image/webp".equals(tipo))
            return b.length>=12 && b[0]=='R' && b[1]=='I' && b[2]=='F' && b[3]=='F'
                && b[8]=='W' && b[9]=='E' && b[10]=='B' && b[11]=='P';
        return false;
    }

    private static List<String> listaTokens(String csv) {
        if (csv==null || csv.isBlank()) return List.of();
        return Arrays.stream(csv.split("[,;\\n]")).map(String::trim).filter(s->!s.isEmpty()).toList();
    }

    private static boolean convenioBloqueado(Config cfg,String convenio) {
        if (convenio==null || convenio.isBlank()) return false;
        String norm=convenio.trim().toLowerCase(Locale.ROOT);
        for (String bloq : listaTokens(cfg.conveniosBloqueados())) {
            String b=bloq.toLowerCase(Locale.ROOT);
            if (!b.isEmpty() && (norm.contains(b) || b.contains(norm))) return true;
        }
        return false;
    }

    private void validarHorarioDisponivel(UUID org,UUID unidade,Config cfg,LocalDate data,LocalTime hora,UUID ignorarId) {
        exigir(data!=null && hora!=null,"Informe a data e o horário da marcação.");
        exigir(!hora.isBefore(cfg.agendaInicio()) && !hora.isAfter(cfg.agendaFim()),
            "Horário fora da grade de coleta da manhã ("+cfg.agendaInicio().format(HORA_FMT)+" às "+cfg.agendaFim().format(HORA_FMT)+").");
        int minInicio=cfg.agendaInicio().getHour()*60+cfg.agendaInicio().getMinute();
        int minHora=hora.getHour()*60+hora.getMinute();
        exigir((minHora-minInicio)%cfg.intervaloMinutos()==0,
            "Escolha um horário válido da grade ("+cfg.intervaloMinutos()+" em "+cfg.intervaloMinutos()+" min).");
        db.sql("SELECT 1 FROM admin.unidade WHERE organizacao_id=? AND id=? FOR KEY SHARE")
            .params(org,unidade).query(Integer.class).single();
        long ocupadas=db.sql("""
            SELECT count(*) FROM labs.recepcao_marcacao
            WHERE organizacao_id=? AND unidade_id=? AND data_agendada=? AND hora_agendada=?
              AND status<>'CANCELADO' AND (?::uuid IS NULL OR id<>?)
            """).params(org,unidade,data,hora,ignorarId,ignorarId).query(Long.class).single();
        if (ocupadas>=cfg.vagasPorHorario())
            throw new Falha(CONFLICT,"Horário "+hora.format(HORA_FMT)+" já está sem vagas para "+data+". Escolha outro horário.");
    }

    private List<ExameItem> normalizarExames(UUID org,UUID unidade,String modalidade,List<ExameItem> entrada) {
        if (entrada==null || entrada.isEmpty()) return List.of();
        exigir(entrada.size()<=40,"Limite de 40 exames por marcação.");
        var catalogo=db.sql("""
            SELECT id,codigo,nome,sinonimos,preco_centavos,jejum_horas,preparo,ativo,revisao
            FROM labs.recepcao_preco_exame WHERE organizacao_id=? AND unidade_id=? AND ativo
            """).params(org,unidade).query(PrecoExame.class).list();
        var saida=new ArrayList<ExameItem>();
        for (var ex : entrada) {
            if (ex==null || ex.nome()==null || ex.nome().isBlank()) continue;
            String nome=texto(ex.nome(),160);
            String codigo=opcional(ex.codigo(),40);
            Long preco=ex.precoCentavos();
            String preparo=opcional(ex.preparo(),300);
            String conf=opcional(ex.confiancaIa(),20).toUpperCase(Locale.ROOT);
            if (!Set.of("","ALTA","MEDIA","BAIXA","MANUAL").contains(conf)) conf="MANUAL";
            var achado=buscarNoCatalogo(catalogo,codigo,nome);
            if (achado!=null) {
                if (codigo.isEmpty()) codigo=achado.codigo();
                if ("PARTICULAR".equals(modalidade) && preco==null) preco=achado.precoCentavos();
                if (preparo.isEmpty()) preparo=resumoPreparo(achado);
            }
            saida.add(new ExameItem(nome,codigo,preco,conf.isEmpty()?"MANUAL":conf,preparo));
        }
        return saida;
    }

    private static PrecoExame buscarNoCatalogo(List<PrecoExame> catalogo,String codigo,String nome) {
        String cNorm=codigo==null ? "" : codigo.trim().toLowerCase(Locale.ROOT);
        String nNorm=nome.trim().toLowerCase(Locale.ROOT);
        for (var p : catalogo) {
            if (!cNorm.isEmpty() && p.codigo().equalsIgnoreCase(cNorm)) return p;
            if (p.nome().toLowerCase(Locale.ROOT).equals(nNorm)) return p;
            for (String sin : listaTokens(p.sinonimos())) {
                if (sin.toLowerCase(Locale.ROOT).equals(nNorm)) return p;
            }
        }
        for (var p : catalogo) {
            String pn=p.nome().toLowerCase(Locale.ROOT);
            if (nNorm.length()>=4 && (pn.contains(nNorm) || nNorm.contains(pn))) return p;
        }
        return null;
    }

    private static String resumoPreparo(PrecoExame p) {
        var sb=new StringBuilder();
        if (p.jejumHoras()!=null && p.jejumHoras()>0) sb.append("Jejum de ").append(p.jejumHoras()).append("h");
        if (!p.preparo().isBlank()) {
            if (!sb.isEmpty()) sb.append(" · ");
            sb.append(p.preparo());
        }
        return sb.toString();
    }

    private List<MarcacaoResumo> listarMarcacoes(UUID org,UUID unidade) {
        record Linha(UUID id,UUID conversaId,String status,String modalidade,String convenioNome,
                     String carteiraNumero,String carteiraValidade,String guiaNumero,String guiaAutorizacao,
                     LocalDate dataAgendada,LocalTime horaAgendada,boolean coletaDomiciliar,boolean urgente,
                     String pacienteNome,String nomeSocial,String cpf,LocalDate dataNascimento,String sexoBiologico,
                     String nomeMae,String responsavel,String rgNumero,String rgEmissor,String cns,
                     String racaCor,String etnia,String celular,boolean viaWhatsapp,String email,
                     String enviarLaudoPor,String cep,String endereco,String numero,String complemento,
                     String bairro,String cidade,String uf,String codIbge,String medicoNome,String medicoCrm,
                     String solicitante,LocalDate dataRequisicao,String cid,String examesJson,
                     Long orcamentoEstimadoCentavos,String triagemJson,OffsetDateTime aceiteLgpdEm,
                     String digitandoPorNome,String registroCompulab,String lancadoPorNome,OffsetDateTime lancadoEm,
                     String motivoCancelamento,long revisao,OffsetDateTime criadoEm) {}
        var linhas=db.sql("""
            SELECT m.id,m.conversa_id,m.status,m.modalidade,m.convenio_nome,m.carteira_numero,m.carteira_validade,
                   m.guia_numero,m.guia_autorizacao,m.data_agendada,m.hora_agendada,m.coleta_domiciliar,m.urgente,
                   m.paciente_nome,m.nome_social,m.cpf,m.data_nascimento,m.sexo_biologico,m.nome_mae,m.responsavel,
                   m.rg_numero,m.rg_emissor,m.cns,m.raca_cor,m.etnia,m.celular,m.via_whatsapp,m.email,
                   m.enviar_laudo_por,m.cep,m.endereco,m.numero,m.complemento,m.bairro,m.cidade,m.uf,m.cod_ibge,
                   m.medico_nome,m.medico_crm,m.solicitante,m.data_requisicao,m.cid,
                   m.exames_json::text AS exames_json,m.orcamento_estimado_centavos,
                   m.triagem_json::text AS triagem_json,m.aceite_lgpd_em,
                   pd.nome AS digitando_por_nome,m.registro_compulab,pl.nome AS lancado_por_nome,
                   m.lancado_em,m.motivo_cancelamento,m.revisao,m.criado_em
            FROM labs.recepcao_marcacao m
            LEFT JOIN admin.vinculo vd ON vd.id=m.digitando_por LEFT JOIN admin.pessoa pd ON pd.id=vd.pessoa_id
            LEFT JOIN admin.vinculo vl ON vl.id=m.lancado_por LEFT JOIN admin.pessoa pl ON pl.id=vl.pessoa_id
            WHERE m.organizacao_id=? AND m.unidade_id=?
            ORDER BY CASE m.status WHEN 'PENDENTE' THEN 0 WHEN 'EM_DIGITACAO' THEN 1
                WHEN 'AGUARDANDO_COMPLEMENTO' THEN 2 WHEN 'LANCADO_COMPULAB' THEN 3 ELSE 4 END,
                m.data_agendada ASC, m.hora_agendada ASC, m.criado_em DESC
            LIMIT 120
            """).params(org,unidade).query(Linha.class).list();
        if (linhas.isEmpty()) return List.of();
        record AnexoRow(UUID marcacaoId,UUID id,String categoria,String nome,String tipo,String legibilidade,OffsetDateTime criadoEm) {}
        var anexosPorMarcacao=new HashMap<UUID,List<AnexoResumo>>();
        for (var a : db.sql("""
            SELECT marcacao_id,id,categoria,nome,tipo,legibilidade,criado_em
            FROM labs.recepcao_anexo WHERE organizacao_id=? AND unidade_id=?
            ORDER BY criado_em ASC
            """).params(org,unidade).query(AnexoRow.class).list()) {
            anexosPorMarcacao.computeIfAbsent(a.marcacaoId(),k->new ArrayList<>())
                .add(new AnexoResumo(a.id(),a.categoria(),a.nome(),a.tipo(),a.legibilidade(),a.criadoEm()));
        }
        var saida=new ArrayList<MarcacaoResumo>(linhas.size());
        for (var l : linhas) {
            saida.add(new MarcacaoResumo(l.id(),l.conversaId(),l.status(),l.modalidade(),l.convenioNome(),
                l.carteiraNumero(),l.carteiraValidade(),l.guiaNumero(),l.guiaAutorizacao(),
                l.dataAgendada(),l.horaAgendada(),l.coletaDomiciliar(),l.urgente(),
                l.pacienteNome(),l.nomeSocial(),l.cpf(),l.dataNascimento(),l.sexoBiologico(),
                l.nomeMae(),l.responsavel(),l.rgNumero(),l.rgEmissor(),l.cns(),
                l.racaCor(),l.etnia(),l.celular(),l.viaWhatsapp(),l.email(),
                l.enviarLaudoPor(),l.cep(),l.endereco(),l.numero(),l.complemento(),
                l.bairro(),l.cidade(),l.uf(),l.codIbge(),l.medicoNome(),l.medicoCrm(),
                l.solicitante(),l.dataRequisicao(),l.cid(),lerExames(l.examesJson()),
                l.orcamentoEstimadoCentavos(),lerMapa(l.triagemJson()),
                l.aceiteLgpdEm(),l.digitandoPorNome(),l.registroCompulab(),l.lancadoPorNome(),
                l.lancadoEm(),l.motivoCancelamento(),l.revisao(),l.criadoEm(),
                anexosPorMarcacao.getOrDefault(l.id(),List.of())));
        }
        return saida;
    }

    private List<ExameItem> lerExames(String raw) {
        try {
            return raw==null ? List.of() : json.readValue(raw,new TypeReference<List<ExameItem>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private Map<String,Object> lerMapa(String raw) {
        try {
            return raw==null ? new LinkedHashMap<>() : json.readValue(raw,new TypeReference<LinkedHashMap<String,Object>>() {});
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private String escreverJson(Object obj) {
        try {
            return json.writeValueAsString(obj==null ? Map.of() : obj);
        } catch (Exception e) {
            throw new Falha(BAD_REQUEST,"Estrutura de dados inválida.");
        }
    }

    @GetMapping("/cep")
    public ResponseEntity<RecepcaoIA.EnderecoCep> cep(@AuthenticationPrincipal PortalCliente.Conta conta,
                                                      @PathVariable UUID vinculo,
                                                      @RequestParam UUID unidade,@RequestParam String cep) {
        autorizar(conta,vinculo,unidade,false);
        var res=ia.consultarCep(cep);
        if (res==null) throw new Falha(NOT_FOUND,"CEP não encontrado.");
        return ResponseEntity.ok(res);
    }

    @GetMapping("/painel")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Painel painel(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                         @RequestParam(required=false) UUID unidade,@RequestParam(required=false) LocalDate data) {
        var c=autorizar(conta,vinculo,unidade,false);
        UUID u=resolverUnidade(c,unidade);
        LocalDate hoje=LocalDate.now();
        LocalDate dataAgenda=data==null ? hoje : data;
        var cfg=carregarConfig(c.organizacaoId(),u);
        var agendaDia=calcularAgenda(c.organizacaoId(),u,dataAgenda,cfg);
        var marcacoes=listarMarcacoes(c.organizacaoId(),u);
        record ConvRow(UUID id,String canal,String telefone,String contatoNome,String modo,
                       String motivoTransferencia,String atendenteNome,int naoLidas,
                       OffsetDateTime ultimaMensagemEm,String ultimaPrevia,long revisao,
                       String rascunhoJson,UUID marcacaoId,OffsetDateTime pausadaAte,int totalAnexosRascunho) {}
        var conversas=db.sql("""
            SELECT cv.id,cv.canal,cv.telefone,cv.contato_nome,cv.modo,cv.motivo_transferencia,
                   p.nome AS atendente_nome,cv.nao_lidas,cv.ultima_mensagem_em,cv.ultima_previa,cv.revisao,
                   cv.rascunho_json::text AS rascunho_json,cv.marcacao_id,cv.pausada_ate,
                   (SELECT count(*)::int FROM labs.recepcao_anexo_rascunho ar
                    WHERE ar.organizacao_id=cv.organizacao_id AND ar.unidade_id=cv.unidade_id AND ar.conversa_id=cv.id) AS total_anexos_rascunho
            FROM labs.recepcao_conversa cv
            LEFT JOIN admin.vinculo v ON v.id=cv.atendente_vinculo_id
            LEFT JOIN admin.pessoa p ON p.id=v.pessoa_id
            WHERE cv.organizacao_id=? AND cv.unidade_id=?
            ORDER BY CASE cv.modo WHEN 'AGUARDANDO_HUMANO' THEN 0 WHEN 'HUMANO_ATIVO' THEN 1
                WHEN 'IA_ATIVA' THEN 2 ELSE 3 END, cv.ultima_mensagem_em DESC
            LIMIT 100
            """).params(c.organizacaoId(),u).query(ConvRow.class).list().stream()
            .map(r->new ConversaItem(r.id(),r.canal(),r.telefone(),r.contatoNome(),r.modo(),
                r.motivoTransferencia(),r.atendenteNome(),r.naoLidas(),r.ultimaMensagemEm(),
                r.ultimaPrevia(),r.revisao(),lerMapa(r.rascunhoJson()),r.marcacaoId(),r.pausadaAte(),
                r.totalAnexosRascunho())).toList();
        var precos=db.sql("""
            SELECT id,codigo,nome,sinonimos,preco_centavos,jejum_horas,preparo,ativo,revisao
            FROM labs.recepcao_preco_exame WHERE organizacao_id=? AND unidade_id=?
            ORDER BY ativo DESC, nome ASC
            """).params(c.organizacaoId(),u).query(PrecoExame.class).list();
        long pendentes=marcacoes.stream().filter(m->"PENDENTE".equals(m.status())).count();
        long aguardandoComp=marcacoes.stream().filter(m->"AGUARDANDO_COMPLEMENTO".equals(m.status())).count();
        long emDig=marcacoes.stream().filter(m->"EM_DIGITACAO".equals(m.status())).count();
        long lancadosHoje=marcacoes.stream().filter(m->"LANCADO_COMPULAB".equals(m.status())
            && m.lancadoEm()!=null && m.lancadoEm().toLocalDate().equals(hoje)).count();
        long aguardandoHum=conversas.stream().filter(cv->"AGUARDANDO_HUMANO".equals(cv.modo())).count();
        long naoLidas=conversas.stream().mapToLong(ConversaItem::naoLidas).sum();
        var integracao=new IntegracaoStatus(ia.configurada(c.organizacaoId()),whatsApp.tokenConfigurado(),
            whatsApp.appSecretConfigurado(),whatsApp.verifyTokenConfigurado(),"/webhooks/whatsapp");
        return new Painel(rotinas.unidades(c),u,hoje,dataAgenda,"administrador".equals(c.papel()),
            cfg,integracao,new Contadores(pendentes,aguardandoComp,emDig,lancadosHoje,aguardandoHum,naoLidas),
            agendaDia,marcacoes,conversas,precos);
    }

    @GetMapping("/agenda")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<HorarioSlot> agenda(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                    @RequestParam UUID unidade,@RequestParam LocalDate data) {
        var c=autorizar(conta,vinculo,unidade,false);
        return calcularAgenda(c.organizacaoId(),unidade,data,carregarConfig(c.organizacaoId(),unidade));
    }

    @PostMapping("/config")
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public Config salvarConfig(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                               @RequestBody PedidoConfig p) {
        exigir(p!=null && p.unidade()!=null,"Informe a unidade.");
        var c=autorizar(conta,vinculo,p.unidade(),true);
        String modo=opcional(p.modoWhatsapp(),20).toUpperCase(Locale.ROOT);
        if (modo.isEmpty()) modo="COEXISTENCE";
        exigir(MODOS_WHATS.contains(modo),"Modo do WhatsApp inválido.");
        LocalTime expIni=p.expedienteInicio()==null ? LocalTime.of(7,0) : p.expedienteInicio();
        LocalTime expFim=p.expedienteFim()==null ? LocalTime.of(17,0) : p.expedienteFim();
        exigir(expIni.isBefore(expFim),"O início do expediente deve ser anterior ao término.");
        LocalTime agIni=p.agendaInicio()==null ? LocalTime.of(7,0) : p.agendaInicio();
        LocalTime agFim=p.agendaFim()==null ? LocalTime.of(11,30) : p.agendaFim();
        exigir(agIni.isBefore(agFim),"O início da agenda da manhã deve ser anterior ao término.");
        int intervalo=p.intervaloMinutos()==null ? 15 : p.intervaloMinutos();
        exigir(INTERVALOS.contains(intervalo),"Intervalo da agenda deve ser 10, 15, 20, 30 ou 60 minutos.");
        int vagas=p.vagasPorHorario()==null ? 3 : p.vagasPorHorario();
        exigir(vagas>=1 && vagas<=50,"Vagas por horário devem ficar entre 1 e 50.");
        int pausa=p.pausaIaHoras()==null ? 12 : p.pausaIaHoras();
        exigir(pausa>=1 && pausa<=72,"Pausa da IA deve ficar entre 1 e 72 horas.");
        String url=opcional(p.portalResultadosUrl(),255);
        exigir(url.isEmpty() || url.startsWith("https://") || url.startsWith("http://"),
            "Informe a URL completa do portal de resultados (ex.: https://bioresultados.com.br).");
        String dias=opcional(p.diasExpediente(),20);
        if (dias.isEmpty()) dias="1,2,3,4,5,6";
        exigir(dias.matches("[1-7](,[1-7])*"),"Dias de expediente inválidos.");
        boolean iaAtiva=p.iaAtiva()==null || p.iaAtiva();
        boolean domAtiva=p.coletaDomiciliarAtiva()==null || p.coletaDomiciliarAtiva();
        String aceitos=opcional(p.conveniosAceitos(),1000);
        String bloq=opcional(p.conveniosBloqueados(),500);
        String msgBloq=opcional(p.mensagemBloqueioConvenio(),500);
        String msgBoas=opcional(p.mensagemBoasVindas(),500);
        String phoneId=opcional(p.whatsappPhoneNumberId(),64);
        exigir(phoneId.isEmpty() || phoneId.matches("[0-9]{6,32}"),"Phone Number ID da Meta deve conter apenas dígitos.");
        String wabaId=opcional(p.whatsappWabaId(),64);
        exigir(wabaId.isEmpty() || wabaId.matches("[0-9]{6,32}"),"WABA ID da Meta deve conter apenas dígitos.");
        String numExib=opcional(p.whatsappNumeroExibicao(),30);
        boolean verificado=Boolean.TRUE.equals(p.whatsappVerificado());
        String modChat=opcional(p.openaiModeloChat(),64);
        if (modChat.isEmpty()) modChat="gpt-4.1-mini";
        String modVisao=opcional(p.openaiModeloVisao(),64);
        if (modVisao.isEmpty()) modVisao="gpt-4.1";
        String modAudio=opcional(p.openaiModeloAudio(),64);
        if (modAudio.isEmpty()) modAudio="gpt-4o-mini-transcribe";

        var existente=db.sql("SELECT revisao FROM labs.recepcao_config WHERE organizacao_id=? AND unidade_id=?")
            .params(c.organizacaoId(),p.unidade()).query(Long.class).optional();
        long novaRev;
        if (existente.isEmpty()) {
            exigir(p.revisao()==null || p.revisao()==0,"Atualize a tela antes de salvar.");
            db.sql("""
                INSERT INTO labs.recepcao_config(organizacao_id,unidade_id,ia_ativa,modo_whatsapp,
                    expediente_inicio,expediente_fim,dias_expediente,agenda_inicio,agenda_fim,
                    intervalo_minutos,vagas_por_horario,coleta_domiciliar_ativa,portal_resultados_url,
                    convenios_aceitos,convenios_bloqueados,mensagem_bloqueio_convenio,mensagem_boas_vindas,
                    pausa_ia_horas,whatsapp_phone_number_id,whatsapp_waba_id,whatsapp_numero_exibicao,
                    whatsapp_verificado,openai_modelo_chat,openai_modelo_visao,openai_modelo_audio,atualizado_por)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """).params(c.organizacaoId(),p.unidade(),iaAtiva,modo,expIni,expFim,dias,agIni,agFim,
                intervalo,vagas,domAtiva,url,aceitos,bloq,msgBloq,msgBoas,pausa,
                phoneId,wabaId,numExib,verificado,modChat,modVisao,modAudio,c.vinculoId()).update();
            novaRev=1;
        } else {
            exigir(p.revisao()!=null,"Informe a revisão atual.");
            int atualizados=db.sql("""
                UPDATE labs.recepcao_config SET ia_ativa=?,modo_whatsapp=?,expediente_inicio=?,expediente_fim=?,
                    dias_expediente=?,agenda_inicio=?,agenda_fim=?,intervalo_minutos=?,vagas_por_horario=?,
                    coleta_domiciliar_ativa=?,portal_resultados_url=?,convenios_aceitos=?,convenios_bloqueados=?,
                    mensagem_bloqueio_convenio=?,mensagem_boas_vindas=?,pausa_ia_horas=?,
                    whatsapp_phone_number_id=?,whatsapp_waba_id=?,whatsapp_numero_exibicao=?,whatsapp_verificado=?,
                    openai_modelo_chat=?,openai_modelo_visao=?,openai_modelo_audio=?,
                    revisao=revisao+1,atualizado_por=?,atualizado_em=clock_timestamp()
                WHERE organizacao_id=? AND unidade_id=? AND revisao=?
                """).params(iaAtiva,modo,expIni,expFim,dias,agIni,agFim,intervalo,vagas,domAtiva,url,
                aceitos,bloq,msgBloq,msgBoas,pausa,phoneId,wabaId,numExib,verificado,
                modChat,modVisao,modAudio,c.vinculoId(),c.organizacaoId(),p.unidade(),p.revisao()).update();
            if (atualizados==0) throw new Falha(CONFLICT,"A configuração foi alterada por outra pessoa. Atualize a página.");
            novaRev=p.revisao()+1;
        }
        registrarEvento(c.organizacaoId(),p.unidade(),c.vinculoId(),"config",p.unidade(),
            "Configuração da recepção atualizada",novaRev,"");
        return carregarConfig(c.organizacaoId(),p.unidade());
    }

    @PostMapping("/precos")
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> gerenciarPrecos(@AuthenticationPrincipal PortalCliente.Conta conta,
                                              @PathVariable UUID vinculo,@RequestBody PedidoPreco p) {
        exigir(p!=null && p.unidade()!=null,"Informe a unidade.");
        var c=autorizar(conta,vinculo,p.unidade(),true);
        String acao=opcional(p.acao(),24).toLowerCase(Locale.ROOT);
        switch (acao) {
            case "criar" -> {
                exigir(p.envio()!=null,"Identificador de envio obrigatório.");
                String nome=texto(p.nome(),160);
                exigir(p.precoCentavos()!=null && p.precoCentavos()>=0 && p.precoCentavos()<=100000000L,"Informe um preço válido.");
                exigir(p.jejumHoras()==null || (p.jejumHoras()>=0 && p.jejumHoras()<=48),"Jejum deve estar entre 0 e 48 horas.");
                UUID id=db.sql("""
                    INSERT INTO labs.recepcao_preco_exame(organizacao_id,unidade_id,codigo,nome,sinonimos,
                        preco_centavos,jejum_horas,preparo,envio,criado_por)
                    VALUES (?,?,?,?,?,?,?,?,?,?) RETURNING id
                    """).params(c.organizacaoId(),p.unidade(),opcional(p.codigo(),40),nome,opcional(p.sinonimos(),300),
                    p.precoCentavos(),p.jejumHoras(),opcional(p.preparo(),600),p.envio(),c.vinculoId()).query(UUID.class).single();
                registrarEvento(c.organizacaoId(),p.unidade(),c.vinculoId(),"preco",id,"Exame incluído na tabela particular",1L,"");
                return Map.of("id",id);
            }
            case "editar" -> {
                exigir(p.id()!=null && p.revisao()!=null,"Informe o exame e a revisão.");
                String nome=texto(p.nome(),160);
                exigir(p.precoCentavos()!=null && p.precoCentavos()>=0 && p.precoCentavos()<=100000000L,"Informe um preço válido.");
                exigir(p.jejumHoras()==null || (p.jejumHoras()>=0 && p.jejumHoras()<=48),"Jejum deve estar entre 0 e 48 horas.");
                int n=db.sql("""
                    UPDATE labs.recepcao_preco_exame SET codigo=?,nome=?,sinonimos=?,preco_centavos=?,
                        jejum_horas=?,preparo=?,revisao=revisao+1,atualizado_em=clock_timestamp()
                    WHERE organizacao_id=? AND unidade_id=? AND id=? AND revisao=?
                    """).params(opcional(p.codigo(),40),nome,opcional(p.sinonimos(),300),p.precoCentavos(),
                    p.jejumHoras(),opcional(p.preparo(),600),c.organizacaoId(),p.unidade(),p.id(),p.revisao()).update();
                if (n==0) throw new Falha(CONFLICT,"Exame alterado por outra pessoa. Atualize a tabela.");
                registrarEvento(c.organizacaoId(),p.unidade(),c.vinculoId(),"preco",p.id(),"Exame atualizado na tabela particular",p.revisao()+1,"");
                return Map.of("id",p.id());
            }
            case "inativar","reativar" -> {
                exigir(p.id()!=null && p.revisao()!=null,"Informe o exame e a revisão.");
                boolean ativo="reativar".equals(acao);
                int n=db.sql("""
                    UPDATE labs.recepcao_preco_exame SET ativo=?,revisao=revisao+1,atualizado_em=clock_timestamp()
                    WHERE organizacao_id=? AND unidade_id=? AND id=? AND revisao=?
                    """).params(ativo,c.organizacaoId(),p.unidade(),p.id(),p.revisao()).update();
                if (n==0) throw new Falha(CONFLICT,"Exame alterado por outra pessoa. Atualize a tabela.");
                registrarEvento(c.organizacaoId(),p.unidade(),c.vinculoId(),"preco",p.id(),
                    ativo?"Exame reativado na tabela particular":"Exame inativado na tabela particular",p.revisao()+1,"");
                return Map.of("id",p.id());
            }
            case "importar_csv" -> {
                exigir(p.csv()!=null && !p.csv().isBlank(),"Envie o conteúdo CSV.");
                String[] linhas=p.csv().replace("\r\n","\n").replace("\r","\n").split("\n");
                exigir(linhas.length<=501,"Limite de 500 exames por importação CSV.");
                int importados=0;
                for (int i=0;i<linhas.length;i++) {
                    String ln=linhas[i].trim();
                    if (ln.isEmpty()) continue;
                    String[] cols=ln.split(";",-1);
                    if (i==0 && cols.length>=2 && cols[0].toLowerCase(Locale.ROOT).contains("cod") && cols[1].toLowerCase(Locale.ROOT).contains("nome"))
                        continue;
                    exigir(cols.length>=4,"Linha "+(i+1)+": use codigo;nome;sinonimos;preco;jejum_horas;preparo");
                    String codigo=opcional(cols[0],40);
                    String nome=texto(cols[1],160);
                    String sin=opcional(cols[2],300);
                    long centavos=parseCentavos(cols[3],i+1);
                    Integer jejum=cols.length>4 && !cols[4].isBlank() ? parseJejum(cols[4],i+1) : null;
                    String preparo=cols.length>5 ? opcional(cols[5],600) : "";
                    var existente=db.sql("""
                        SELECT id FROM labs.recepcao_preco_exame
                        WHERE organizacao_id=? AND unidade_id=? AND lower(trim(nome))=lower(trim(?)) AND ativo
                        """).params(c.organizacaoId(),p.unidade(),nome).query(UUID.class).optional();
                    if (existente.isPresent()) {
                        db.sql("""
                            UPDATE labs.recepcao_preco_exame SET codigo=?,sinonimos=?,preco_centavos=?,
                                jejum_horas=?,preparo=?,revisao=revisao+1,atualizado_em=clock_timestamp()
                            WHERE organizacao_id=? AND unidade_id=? AND id=?
                            """).params(codigo,sin,centavos,jejum,preparo,c.organizacaoId(),p.unidade(),existente.get()).update();
                    } else {
                        db.sql("""
                            INSERT INTO labs.recepcao_preco_exame(organizacao_id,unidade_id,codigo,nome,sinonimos,
                                preco_centavos,jejum_horas,preparo,envio,criado_por)
                            VALUES (?,?,?,?,?,?,?,?,gen_random_uuid(),?)
                            """).params(c.organizacaoId(),p.unidade(),codigo,nome,sin,centavos,jejum,preparo,c.vinculoId()).update();
                    }
                    importados++;
                }
                exigir(importados>0,"Nenhuma linha válida encontrada no CSV.");
                registrarEvento(c.organizacaoId(),p.unidade(),c.vinculoId(),"preco",p.unidade(),
                    "Tabela particular importada via CSV",null,"Total: "+importados);
                return Map.of("importados",importados);
            }
            default -> throw new Falha(BAD_REQUEST,"Ação inválida para tabela de preços.");
        }
    }

    private static long parseCentavos(String bruto,int linha) {
        String s=bruto.trim().replace("R$","").replace(" ","");
        if (s.contains(",") && s.contains(".")) s=s.replace(".","").replace(",",".");
        else s=s.replace(",",".");
        try {
            var val=new BigDecimal(s).setScale(2,RoundingMode.HALF_UP);
            exigir(val.compareTo(BigDecimal.ZERO)>=0 && val.compareTo(new BigDecimal("1000000"))<=0,
                "Linha "+linha+": preço fora da faixa permitida.");
            return val.movePointRight(2).longValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            throw new Falha(BAD_REQUEST,"Linha "+linha+": preço inválido ("+bruto+").");
        }
    }

    private static int parseJejum(String bruto,int linha) {
        try {
            int j=Integer.parseInt(bruto.trim());
            exigir(j>=0 && j<=48,"Linha "+linha+": jejum deve estar entre 0 e 48 horas.");
            return j;
        } catch (NumberFormatException e) {
            throw new Falha(BAD_REQUEST,"Linha "+linha+": horas de jejum inválidas.");
        }
    }

    private UUID inserirMarcacaoInterna(UUID org,UUID unidade,UUID criadoPor,Config cfg,PedidoMarcacao p,List<FotoValidada> fotos) {
        String mod=opcional(p.modalidade(),20).toUpperCase(Locale.ROOT);
        exigir(MODALIDADES.contains(mod),"Informe a modalidade (Particular, Convênio ou SUS).");
        String conv=opcional(p.convenioNome(),120);
        if ("CONVENIO".equals(mod)) {
            exigir(!conv.isEmpty(),"Informe o nome do convênio.");
            if (convenioBloqueado(cfg,conv)) {
                throw new Falha(BAD_REQUEST,cfg.mensagemBloqueioConvenio().isBlank()
                    ? "Este convênio não é atendido nesta unidade." : cfg.mensagemBloqueioConvenio());
            }
        }
        if ("SUS".equals(mod) && conv.isEmpty()) conv="SUS";
        if ("PARTICULAR".equals(mod) && conv.isEmpty()) conv="Particular";
        boolean domiciliar=Boolean.TRUE.equals(p.coletaDomiciliar());
        if (domiciliar) exigir(cfg.coletaDomiciliarAtiva(),"Coleta domiciliar desativada nesta unidade.");
        validarHorarioDisponivel(org,unidade,cfg,p.dataAgendada(),p.horaAgendada(),null);
        String sexo=opcional(p.sexoBiologico(),12).toUpperCase(Locale.ROOT);
        exigir(SEXOS.contains(sexo),"Sexo biológico deve ser M ou F.");
        String paciente=texto(p.pacienteNome(),160);
        var exames=normalizarExames(org,unidade,mod,p.exames());
        Long orcamento=p.orcamentoEstimadoCentavos();
        if ("PARTICULAR".equals(mod) && orcamento==null && !exames.isEmpty()) {
            long soma=0; boolean temPreco=false;
            for (var ex : exames) if (ex.precoCentavos()!=null) { soma+=ex.precoCentavos(); temPreco=true; }
            if (temPreco) orcamento=soma;
        }
        UUID id=db.sql("""
            INSERT INTO labs.recepcao_marcacao(
                organizacao_id,unidade_id,conversa_id,modalidade,convenio_nome,carteira_numero,
                carteira_validade,guia_numero,guia_autorizacao,data_agendada,hora_agendada,
                coleta_domiciliar,urgente,paciente_nome,nome_social,cpf,data_nascimento,
                sexo_biologico,nome_mae,responsavel,rg_numero,rg_emissor,cns,raca_cor,etnia,
                celular,via_whatsapp,email,enviar_laudo_por,cep,endereco,numero,complemento,
                bairro,cidade,uf,cod_ibge,medico_nome,medico_crm,solicitante,data_requisicao,
                cid,exames_json,orcamento_estimado_centavos,triagem_json,aceite_lgpd_em,envio,criado_por)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,
                    CAST(? AS jsonb),?,CAST(? AS jsonb),?,?,?)
            RETURNING id
            """).params(
            org,unidade,p.conversaId(),mod,conv,opcional(p.carteiraNumero(),60),
            opcional(p.carteiraValidade(),20),opcional(p.guiaNumero(),60),opcional(p.guiaAutorizacao(),60),
            p.dataAgendada(),p.horaAgendada(),domiciliar,Boolean.TRUE.equals(p.urgente()),
            paciente,opcional(p.nomeSocial(),160),opcional(p.cpf(),20),p.dataNascimento(),sexo,
            opcional(p.nomeMae(),160),opcional(p.responsavel(),160),opcional(p.rgNumero(),40),
            opcional(p.rgEmissor(),40),opcional(p.cns(),30),opcional(p.racaCor(),30),opcional(p.etnia(),80),
            opcional(p.celular(),30),p.viaWhatsapp()==null || p.viaWhatsapp(),opcional(p.email(),254),
            opcional(p.enviarLaudoPor(),40).isEmpty()?"WHATSAPP":opcional(p.enviarLaudoPor(),40),
            opcional(p.cep(),12),opcional(p.endereco(),180),opcional(p.numero(),20),
            opcional(p.complemento(),80),opcional(p.bairro(),100),opcional(p.cidade(),100),
            opcional(p.uf(),2).toUpperCase(Locale.ROOT),opcional(p.codIbge(),12),
            opcional(p.medicoNome(),160),opcional(p.medicoCrm(),30),opcional(p.solicitante(),160),
            p.dataRequisicao(),opcional(p.cid(),20),escreverJson(exames),orcamento,
            escreverJson(p.triagem()),Boolean.TRUE.equals(p.aceiteLgpd())?OffsetDateTime.now():null,
            p.envio()==null?UUID.randomUUID():p.envio(),criadoPor
        ).query(UUID.class).single();
        for (var f : fotos) {
            db.sql("""
                INSERT INTO labs.recepcao_anexo(organizacao_id,unidade_id,marcacao_id,categoria,nome,tipo,dados,legibilidade,criado_por)
                VALUES (?,?,?,?,?,?,?,?,?)
                """).params(org,unidade,id,f.categoria(),f.nome(),f.tipo(),f.dados(),f.legibilidade(),criadoPor).update();
        }
        registrarEvento(org,unidade,criadoPor,"marcacao",id,"Marcação pendente registrada",1L,"");
        return id;
    }

    @PostMapping("/marcacoes")
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> gerenciarMarcacao(@AuthenticationPrincipal PortalCliente.Conta conta,
                                                @PathVariable UUID vinculo,@RequestBody PedidoMarcacao p) {
        exigir(p!=null && p.unidade()!=null,"Informe a unidade.");
        var c=autorizar(conta,vinculo,p.unidade(),false);
        var cfg=carregarConfig(c.organizacaoId(),p.unidade());
        String acao=opcional(p.acao(),30).toLowerCase(Locale.ROOT);
        switch (acao) {
            case "criar" -> {
                exigir(p.envio()!=null,"Identificador de envio obrigatório.");
                List<FotoValidada> fotos=new ArrayList<>();
                if (p.anexos()!=null) {
                    exigir(p.anexos().size()<=6,"Máximo de 6 fotos por marcação.");
                    for (var an : p.anexos()) fotos.add(validarAnexo(an));
                }
                UUID id=inserirMarcacaoInterna(c.organizacaoId(),p.unidade(),c.vinculoId(),cfg,p,fotos);
                return Map.of("id",id,"revisao",1L);
            }
            case "editar" -> {
                exigir(p.id()!=null && p.revisao()!=null,"Informe a marcação e a revisão.");
                String mod=opcional(p.modalidade(),20).toUpperCase(Locale.ROOT);
                exigir(MODALIDADES.contains(mod),"Modalidade inválida.");
                String conv=opcional(p.convenioNome(),120);
                if ("CONVENIO".equals(mod) && convenioBloqueado(cfg,conv)) {
                    throw new Falha(BAD_REQUEST,cfg.mensagemBloqueioConvenio().isBlank()
                        ? "Este convênio não é atendido nesta unidade." : cfg.mensagemBloqueioConvenio());
                }
                validarHorarioDisponivel(c.organizacaoId(),p.unidade(),cfg,p.dataAgendada(),p.horaAgendada(),p.id());
                String sexo=opcional(p.sexoBiologico(),12).toUpperCase(Locale.ROOT);
                exigir(SEXOS.contains(sexo),"Sexo biológico inválido.");
                var exames=normalizarExames(c.organizacaoId(),p.unidade(),mod,p.exames());
                Long orcamento=p.orcamentoEstimadoCentavos();
                if ("PARTICULAR".equals(mod) && orcamento==null && !exames.isEmpty()) {
                    long soma=0; boolean tem=false;
                    for (var ex : exames) if (ex.precoCentavos()!=null) { soma+=ex.precoCentavos(); tem=true; }
                    if (tem) orcamento=soma;
                }
                int n=db.sql("""
                    UPDATE labs.recepcao_marcacao SET
                        modalidade=?,convenio_nome=?,carteira_numero=?,carteira_validade=?,guia_numero=?,
                        guia_autorizacao=?,data_agendada=?,hora_agendada=?,coleta_domiciliar=?,urgente=?,
                        paciente_nome=?,nome_social=?,cpf=?,data_nascimento=?,sexo_biologico=?,nome_mae=?,
                        responsavel=?,rg_numero=?,rg_emissor=?,cns=?,raca_cor=?,etnia=?,celular=?,via_whatsapp=?,
                        email=?,enviar_laudo_por=?,cep=?,endereco=?,numero=?,complemento=?,bairro=?,cidade=?,
                        uf=?,cod_ibge=?,medico_nome=?,medico_crm=?,solicitante=?,data_requisicao=?,cid=?,
                        exames_json=CAST(? AS jsonb),orcamento_estimado_centavos=?,triagem_json=CAST(? AS jsonb),
                        revisao=revisao+1,atualizado_em=clock_timestamp()
                    WHERE organizacao_id=? AND unidade_id=? AND id=? AND revisao=? AND status<>'CANCELADO'
                    """).params(
                    mod,conv,opcional(p.carteiraNumero(),60),opcional(p.carteiraValidade(),20),
                    opcional(p.guiaNumero(),60),opcional(p.guiaAutorizacao(),60),p.dataAgendada(),p.horaAgendada(),
                    Boolean.TRUE.equals(p.coletaDomiciliar()),Boolean.TRUE.equals(p.urgente()),
                    texto(p.pacienteNome(),160),opcional(p.nomeSocial(),160),opcional(p.cpf(),20),
                    p.dataNascimento(),sexo,opcional(p.nomeMae(),160),opcional(p.responsavel(),160),
                    opcional(p.rgNumero(),40),opcional(p.rgEmissor(),40),opcional(p.cns(),30),
                    opcional(p.racaCor(),30),opcional(p.etnia(),80),opcional(p.celular(),30),
                    p.viaWhatsapp()==null || p.viaWhatsapp(),opcional(p.email(),254),
                    opcional(p.enviarLaudoPor(),40).isEmpty()?"WHATSAPP":opcional(p.enviarLaudoPor(),40),
                    opcional(p.cep(),12),opcional(p.endereco(),180),opcional(p.numero(),20),
                    opcional(p.complemento(),80),opcional(p.bairro(),100),opcional(p.cidade(),100),
                    opcional(p.uf(),2).toUpperCase(Locale.ROOT),opcional(p.codIbge(),12),
                    opcional(p.medicoNome(),160),opcional(p.medicoCrm(),30),opcional(p.solicitante(),160),
                    p.dataRequisicao(),opcional(p.cid(),20),escreverJson(exames),orcamento,
                    escreverJson(p.triagem()),c.organizacaoId(),p.unidade(),p.id(),p.revisao()
                ).update();
                if (n==0) throw new Falha(CONFLICT,"Marcação alterada por outra pessoa ou cancelada. Atualize a fila.");
                registrarEvento(c.organizacaoId(),p.unidade(),c.vinculoId(),"marcacao",p.id(),"Ficha da marcação atualizada",p.revisao()+1,"");
                return Map.of("id",p.id(),"revisao",p.revisao()+1);
            }
            case "assumir_digitacao" -> {
                exigir(p.id()!=null && p.revisao()!=null,"Informe a marcação e a revisão.");
                int n=db.sql("""
                    UPDATE labs.recepcao_marcacao SET status='EM_DIGITACAO',digitando_por=?,
                        revisao=revisao+1,atualizado_em=clock_timestamp()
                    WHERE organizacao_id=? AND unidade_id=? AND id=? AND revisao=?
                      AND status IN ('PENDENTE','AGUARDANDO_COMPLEMENTO','EM_DIGITACAO')
                    """).params(c.vinculoId(),c.organizacaoId(),p.unidade(),p.id(),p.revisao()).update();
                if (n==0) throw new Falha(CONFLICT,"Outra atendente já atualizou esta marcação. Recarregue a fila.");
                registrarEvento(c.organizacaoId(),p.unidade(),c.vinculoId(),"marcacao",p.id(),"Marcação assumida para digitação no CompuLab",p.revisao()+1,"");
                return Map.of("id",p.id(),"revisao",p.revisao()+1);
            }
            case "pedir_complemento" -> {
                exigir(p.id()!=null && p.revisao()!=null,"Informe a marcação e a revisão.");
                String msg=texto(p.mensagemPaciente(),1000);
                var convId=db.sql("""
                    UPDATE labs.recepcao_marcacao SET status='AGUARDANDO_COMPLEMENTO',
                        revisao=revisao+1,atualizado_em=clock_timestamp()
                    WHERE organizacao_id=? AND unidade_id=? AND id=? AND revisao=?
                      AND status IN ('PENDENTE','EM_DIGITACAO','AGUARDANDO_COMPLEMENTO')
                    RETURNING conversa_id
                    """).params(c.organizacaoId(),p.unidade(),p.id(),p.revisao()).query(UUID.class).optional();
                if (convId.isEmpty()) throw new Falha(CONFLICT,"Marcação atualizada por outra pessoa. Recarregue a fila.");
                if (convId.get()!=null) {
                    anexarMensagemHumana(c.organizacaoId(),p.unidade(),convId.get(),c.vinculoId(),"HUMANO_PAINEL",msg,cfg);
                }
                registrarEvento(c.organizacaoId(),p.unidade(),c.vinculoId(),"marcacao",p.id(),"Complemento solicitado ao paciente",p.revisao()+1,"");
                return Map.of("id",p.id(),"revisao",p.revisao()+1);
            }
            case "lancar_compulab" -> {
                exigir(p.id()!=null && p.revisao()!=null,"Informe a marcação e a revisão.");
                String reg=opcional(p.registroCompulab(),40);
                var convId=db.sql("""
                    UPDATE labs.recepcao_marcacao SET status='LANCADO_COMPULAB',registro_compulab=?,
                        lancado_por=?,lancado_em=clock_timestamp(),revisao=revisao+1,atualizado_em=clock_timestamp()
                    WHERE organizacao_id=? AND unidade_id=? AND id=? AND revisao=?
                      AND status IN ('PENDENTE','EM_DIGITACAO','AGUARDANDO_COMPLEMENTO')
                    RETURNING conversa_id
                    """).params(reg,c.vinculoId(),c.organizacaoId(),p.unidade(),p.id(),p.revisao()).query(UUID.class).optional();
                if (convId.isEmpty()) throw new Falha(CONFLICT,"Marcação já lançada, cancelada ou alterada. Atualize a fila.");
                String msg=opcional(p.mensagemPaciente(),1000);
                if (!msg.isEmpty() && convId.get()!=null) {
                    anexarMensagemHumana(c.organizacaoId(),p.unidade(),convId.get(),c.vinculoId(),"HUMANO_PAINEL",msg,cfg);
                }
                registrarEvento(c.organizacaoId(),p.unidade(),c.vinculoId(),"marcacao",p.id(),
                    "Marcação lançada no CompuLab",p.revisao()+1,reg.isEmpty()?"":"Registro "+reg);
                return Map.of("id",p.id(),"revisao",p.revisao()+1);
            }
            case "cancelar" -> {
                exigir(p.id()!=null && p.revisao()!=null,"Informe a marcação e a revisão.");
                String motivo=texto(p.motivo(),300);
                int n=db.sql("""
                    UPDATE labs.recepcao_marcacao SET status='CANCELADO',motivo_cancelamento=?,
                        revisao=revisao+1,atualizado_em=clock_timestamp()
                    WHERE organizacao_id=? AND unidade_id=? AND id=? AND revisao=? AND status<>'CANCELADO'
                    """).params(motivo,c.organizacaoId(),p.unidade(),p.id(),p.revisao()).update();
                if (n==0) throw new Falha(CONFLICT,"Marcação alterada ou já cancelada.");
                registrarEvento(c.organizacaoId(),p.unidade(),c.vinculoId(),"marcacao",p.id(),"Marcação cancelada",p.revisao()+1,"");
                return Map.of("id",p.id(),"revisao",p.revisao()+1);
            }
            default -> throw new Falha(BAD_REQUEST,"Ação inválida para marcação.");
        }
    }

    @PostMapping("/marcacoes/{id}/anexos")
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public AnexoResumo adicionarAnexo(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                      @PathVariable UUID id,@RequestBody PedidoAnexo p) {
        exigir(p!=null && p.unidade()!=null,"Informe a unidade.");
        var c=autorizar(conta,vinculo,p.unidade(),false);
        boolean existe=db.sql("SELECT EXISTS(SELECT 1 FROM labs.recepcao_marcacao WHERE organizacao_id=? AND unidade_id=? AND id=?)")
            .params(c.organizacaoId(),p.unidade(),id).query(Boolean.class).single();
        if (!existe) throw new Falha(NOT_FOUND,"Marcação não encontrada.");
        long qtd=db.sql("SELECT count(*) FROM labs.recepcao_anexo WHERE organizacao_id=? AND unidade_id=? AND marcacao_id=?")
            .params(c.organizacaoId(),p.unidade(),id).query(Long.class).single();
        exigir(qtd<6,"Máximo de 6 anexos por marcação.");
        var foto=validarAnexo(new AnexoEntrada(p.categoria(),p.nome(),p.tipo(),p.base64(),p.legibilidade()));
        var anexo=db.sql("""
            INSERT INTO labs.recepcao_anexo(organizacao_id,unidade_id,marcacao_id,categoria,nome,tipo,dados,legibilidade,criado_por)
            VALUES (?,?,?,?,?,?,?,?,?)
            RETURNING id,categoria,nome,tipo,legibilidade,criado_em
            """).params(c.organizacaoId(),p.unidade(),id,foto.categoria(),foto.nome(),foto.tipo(),foto.dados(),foto.legibilidade(),c.vinculoId())
            .query(AnexoResumo.class).single();
        registrarEvento(c.organizacaoId(),p.unidade(),c.vinculoId(),"marcacao",id,"Anexo adicionado à marcação",null,"");
        return anexo;
    }

    @GetMapping("/anexos/{anexoId}")
    @Transactional(readOnly=true)
    public ResponseEntity<byte[]> baixarAnexo(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                              @PathVariable UUID anexoId,@RequestParam UUID unidade) {
        var c=autorizar(conta,vinculo,unidade,false);
        record Binario(String tipo,String nome,byte[] dados) {}
        var bin=db.sql("""
            SELECT tipo,nome,dados FROM labs.recepcao_anexo
            WHERE organizacao_id=? AND unidade_id=? AND id=?
            """).params(c.organizacaoId(),unidade,anexoId).query(Binario.class).optional()
            .orElseThrow(()->new Falha(NOT_FOUND,"Anexo não encontrado."));
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header("X-Content-Type-Options","nosniff")
            .contentType(MediaType.parseMediaType(bin.tipo()))
            .body(bin.dados());
    }

    @GetMapping("/agenda/csv")
    @Transactional(readOnly=true)
    public ResponseEntity<byte[]> exportarAgendaCsv(@AuthenticationPrincipal PortalCliente.Conta conta,
                                                    @PathVariable UUID vinculo,@RequestParam UUID unidade,
                                                    @RequestParam(required=false) LocalDate data) {
        var c=autorizar(conta,vinculo,unidade,false);
        LocalDate alvo=data==null ? LocalDate.now() : data;
        var linhas=listarMarcacoes(c.organizacaoId(),unidade).stream()
            .filter(m->alvo.equals(m.dataAgendada()) && !"CANCELADO".equals(m.status()))
            .sorted(Comparator.comparing(MarcacaoResumo::horaAgendada).thenComparing(MarcacaoResumo::pacienteNome))
            .toList();
        var sb=new StringBuilder("\uFEFFData;Horário;Paciente;CPF;Modalidade;Convênio;Celular;Coleta Domiciliar;Urgente;Exames;Orçamento Particular;Situação;Registro CompuLab\r\n");
        for (var m : linhas) {
            String exs=m.exames().stream().map(ExameItem::nome).reduce((a,b)->a+" | "+b).orElse("");
            String orc=m.orcamentoEstimadoCentavos()==null ? "" : String.format(Locale.forLanguageTag("pt-BR"),"%.2f",m.orcamentoEstimadoCentavos()/100.0);
            sb.append(String.join(";",
                csvCelula(m.dataAgendada().format(DATA_FMT)),
                csvCelula(m.horaAgendada().format(HORA_FMT)),
                csvCelula(m.pacienteNome()),
                csvCelula(m.cpf()),
                csvCelula(m.modalidade()),
                csvCelula(m.convenioNome()),
                csvCelula(m.celular()),
                m.coletaDomiciliar()?"Sim":"Não",
                m.urgente()?"Sim":"Não",
                csvCelula(exs),
                csvCelula(orc),
                csvCelula(m.status()),
                csvCelula(m.registroCompulab())
            )).append("\r\n");
        }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header("Content-Disposition","attachment; filename=agenda-manha-"+alvo+".csv")
            .header("X-Content-Type-Options","nosniff")
            .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
            .body(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/precos/csv")
    @Transactional(readOnly=true)
    public ResponseEntity<byte[]> exportarPrecosCsv(@AuthenticationPrincipal PortalCliente.Conta conta,
                                                    @PathVariable UUID vinculo,@RequestParam UUID unidade) {
        var c=autorizar(conta,vinculo,unidade,false);
        var precos=db.sql("""
            SELECT id,codigo,nome,sinonimos,preco_centavos,jejum_horas,preparo,ativo,revisao
            FROM labs.recepcao_preco_exame WHERE organizacao_id=? AND unidade_id=? AND ativo
            ORDER BY nome ASC
            """).params(c.organizacaoId(),unidade).query(PrecoExame.class).list();
        var sb=new StringBuilder("\uFEFFcodigo;nome;sinonimos;preco;jejum_horas;preparo\r\n");
        if (precos.isEmpty()) {
            sb.append("GLIC;Glicose;glicemia,acucar;18,50;8;Jejum de 8h, água liberada\r\n");
            sb.append("HEMO;Hemograma Completo;hemograma,sangue;28,00;0;Não exige jejum obrigatório\r\n");
            sb.append("COL;Colesterol Total;colesterol;22,00;12;Jejum de 12h\r\n");
        } else {
            for (var p : precos) {
                sb.append(String.join(";",
                    csvCelula(p.codigo()),
                    csvCelula(p.nome()),
                    csvCelula(p.sinonimos()),
                    String.format(Locale.forLanguageTag("pt-BR"),"%.2f",p.precoCentavos()/100.0),
                    p.jejumHoras()==null ? "" : String.valueOf(p.jejumHoras()),
                    csvCelula(p.preparo())
                )).append("\r\n");
            }
        }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header("Content-Disposition","attachment; filename=tabela-particular-recepcao.csv")
            .header("X-Content-Type-Options","nosniff")
            .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
            .body(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/marcacoes/{id}/pdf")
    @Transactional(readOnly=true)
    public ResponseEntity<byte[]> fichaCompulabPdf(@AuthenticationPrincipal PortalCliente.Conta conta,
                                                   @PathVariable UUID vinculo,@PathVariable UUID id,
                                                   @RequestParam UUID unidade) {
        var c=autorizar(conta,vinculo,unidade,false);
        var marcacao=listarMarcacoes(c.organizacaoId(),unidade).stream()
            .filter(m->m.id().equals(id)).findFirst()
            .orElseThrow(()->new Falha(NOT_FOUND,"Marcação não encontrada."));
        var inst=institucional.carregar(c.organizacaoId(),false);
        String unidadeNome=rotinas.unidades(c).stream().filter(u->u.id().equals(unidade))
            .map(RotinasLabs.Unidade::nome).findFirst().orElse("");
        Color corMarca=corMarcaSegura(c.cor());
        byte[] primeiraFoto=db.sql("""
            SELECT dados FROM labs.recepcao_anexo
            WHERE organizacao_id=? AND unidade_id=? AND marcacao_id=? AND tipo IN ('image/jpeg','image/png')
            ORDER BY CASE categoria WHEN 'REQUISICAO' THEN 0 ELSE 1 END, criado_em ASC LIMIT 1
            """).params(c.organizacaoId(),unidade,id).query(byte[].class).optional().orElse(null);

        byte[] pdf=gerarPdfFichaCompulab(c.empresa(),unidadeNome,inst,corMarca,marcacao,primeiraFoto);
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header("Content-Disposition","inline; filename=ficha-compulab-"+marcacao.dataAgendada()+".pdf")
            .header("X-Content-Type-Options","nosniff")
            .contentType(MediaType.APPLICATION_PDF)
            .body(pdf);
    }

    private static String csvCelula(String v) {
        String s=v==null ? "" : v.replace("\r"," ").replace("\n"," ").trim();
        if (!s.isEmpty() && "=+-@\t".indexOf(s.charAt(0))>=0) s="'"+s;
        if (s.contains(";") || s.contains("\"")) s="\""+s.replace("\"","\"\"")+"\"";
        return s;
    }

    private static Color corMarcaSegura(String hex) {
        if (hex!=null && hex.matches("#[0-9a-fA-F]{6}")) {
            try { return Color.decode(hex); } catch (NumberFormatException ignored) {}
        }
        return new Color(0x54,0x2F,0x83);
    }

    private static byte[] gerarPdfFichaCompulab(String empresa,String unidadeNome,Institucional.Dados inst,
                                                Color cor,MarcacaoResumo m,byte[] foto) {
        try (var out=new ByteArrayOutputStream()) {
            var doc=new Document(PageSize.A4,36,36,36,36);
            PdfWriter.getInstance(doc,out);
            doc.open();
            Font fTitulo=FontFactory.getFont(FontFactory.HELVETICA_BOLD,15,cor);
            Font fSub=FontFactory.getFont(FontFactory.HELVETICA,9,new Color(0x59,0x62,0x58));
            Font fSec=FontFactory.getFont(FontFactory.HELVETICA_BOLD,10,Color.WHITE);
            Font fLbl=FontFactory.getFont(FontFactory.HELVETICA_BOLD,8,new Color(0x59,0x62,0x58));
            Font fVal=FontFactory.getFont(FontFactory.HELVETICA,9,new Color(0x20,0x28,0x20));

            String cab=inst.razaoSocial().isBlank() ? empresa : inst.razaoSocial();
            doc.add(new Paragraph(cab+" · Pré-Ficha de Recepção (CompuLab)",fTitulo));
            var meta=new ArrayList<String>();
            if (!unidadeNome.isBlank()) meta.add("Unidade: "+unidadeNome);
            if (!inst.cnpj().isBlank()) meta.add("CNPJ: "+inst.cnpj());
            if (!inst.cnes().isBlank()) meta.add("CNES: "+inst.cnes());
            meta.add("Agendado: "+m.dataAgendada().format(DATA_FMT)+" às "+m.horaAgendada().format(HORA_FMT));
            meta.add("Situação: "+m.status());
            if (!m.registroCompulab().isBlank()) meta.add("CompuLab #"+m.registroCompulab());
            var pMeta=new Paragraph(String.join(" · ",meta),fSub);
            pMeta.setSpacingAfter(10);
            doc.add(pMeta);

            adicionarSecaoPdf(doc,"1. Identificação do Paciente (CompuLab · Ficha)",cor,fSec,fLbl,fVal,new String[][]{
                {"Paciente",m.pacienteNome(),"CPF",m.cpf()},
                {"Nascimento",m.dataNascimento()==null?"":m.dataNascimento().format(DATA_FMT),"Sexo biológico",m.sexoBiologico()},
                {"Nome da mãe",m.nomeMae(),"Nome social / Resp.",String.join(" · ",List.of(m.nomeSocial(),m.responsavel()).stream().filter(s->!s.isBlank()).toList())},
                {"CNS (Cartão SUS)",m.cns(),"Raça / Etnia (BPA-I)",String.join(" · ",List.of(m.racaCor(),m.etnia()).stream().filter(s->!s.isBlank()).toList())}
            });
            String end=String.join(", ",List.of(m.endereco(),m.numero(),m.complemento(),m.bairro(),m.cidade(),m.uf()).stream().filter(s->!s.isBlank()).toList());
            adicionarSecaoPdf(doc,"2. Contato, Laudo e Endereço",cor,fSec,fLbl,fVal,new String[][]{
                {"Celular / WhatsApp",m.celular(),"Enviar laudo por",m.enviarLaudoPor()},
                {"E-mail",m.email(),"CEP / IBGE",String.join(" · ",List.of(m.cep(),m.codIbge()).stream().filter(s->!s.isBlank()).toList())},
                {"Endereço completo",end,"Coleta domiciliar / Urg.",(m.coletaDomiciliar()?"CDom Sim":"Unidade")+(m.urgente()?" · URGENTE":"")}
            });
            String exs=m.exames().stream().map(e->(e.codigo().isBlank()?"":e.codigo()+" - ")+e.nome()).reduce((a,b)->a+"; "+b).orElse("Conferir na requisição anexa");
            String orc=m.orcamentoEstimadoCentavos()==null ? "—" : "R$ "+String.format(Locale.forLanguageTag("pt-BR"),"%.2f",m.orcamentoEstimadoCentavos()/100.0);
            adicionarSecaoPdf(doc,"3. Convênio, Médico e Exames (CompuLab · Exames / Carteiras)",cor,fSec,fLbl,fVal,new String[][]{
                {"Modalidade / Convênio",m.modalidade()+(m.convenioNome().isBlank()?"":" · "+m.convenioNome()),"Carteira / Validade",String.join(" · ",List.of(m.carteiraNumero(),m.carteiraValidade()).stream().filter(s->!s.isBlank()).toList())},
                {"Médico / CRM",String.join(" · ",List.of(m.medicoNome(),m.medicoCrm()).stream().filter(s->!s.isBlank()).toList()),"Guia / Autorização",String.join(" · ",List.of(m.guiaNumero(),m.guiaAutorizacao()).stream().filter(s->!s.isBlank()).toList())},
                {"Exames solicitados",exs,"Orçamento estimado",orc}
            });

            if (m.triagem()!=null && !m.triagem().isEmpty()) {
                String triTxt=m.triagem().entrySet().stream()
                    .filter(e->e.getValue()!=null && !String.valueOf(e.getValue()).isBlank())
                    .map(e->e.getKey()+": "+e.getValue()).reduce((a,b)->a+" · "+b).orElse("");
                if (!triTxt.isBlank()) {
                    var pTri=new Paragraph("Triagem pré-analítica: "+triTxt,fVal);
                    pTri.setSpacingBefore(6);
                    doc.add(pTri);
                }
            }
            if (foto!=null && foto.length>0) {
                try {
                    Image img=Image.getInstance(foto);
                    img.scaleToFit(240,180);
                    img.setSpacingBefore(8);
                    doc.add(new Paragraph("Prévia da requisição médica anexa:",fLbl));
                    doc.add(img);
                } catch (Exception ignored) {}
            }
            String lgpd=m.aceiteLgpdEm()==null ? "Aceite LGPD pendente de confirmação presencial." : "Aceite LGPD registrado em "+m.aceiteLgpdEm()+".";
            var pRod=new Paragraph(lgpd+(inst.rodapeDocumentos().isBlank()?"":"\n"+inst.rodapeDocumentos()),fSub);
            pRod.setSpacingBefore(10);
            doc.add(pRod);
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new Falha(INTERNAL_SERVER_ERROR,"Não foi possível gerar o PDF da ficha.");
        }
    }

    private static void adicionarSecaoPdf(Document doc,String titulo,Color cor,Font fSec,Font fLbl,Font fVal,String[][] linhas) throws Exception {
        var tbl=new PdfPTable(2);
        tbl.setWidthPercentage(100);
        tbl.setSpacingBefore(6);
        var head=new PdfPCell(new Phrase(titulo,fSec));
        head.setColspan(2);
        head.setBackgroundColor(cor);
        head.setPadding(5);
        head.setBorderColor(cor);
        tbl.addCell(head);
        for (String[] l : linhas) {
            for (int i=0;i<4;i+=2) {
                var p=new Paragraph();
                p.add(new Phrase(l[i]+":\n",fLbl));
                p.add(new Phrase(l[i+1]==null || l[i+1].isBlank() ? "—" : l[i+1],fVal));
                var cell=new PdfPCell(p);
                cell.setPadding(5);
                cell.setBorderColor(new Color(0xDC,0xE0,0xD6));
                tbl.addCell(cell);
            }
        }
        doc.add(tbl);
    }

    @GetMapping("/conversas/{id}/mensagens")
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public List<MensagemItem> mensagens(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                        @PathVariable UUID id,@RequestParam UUID unidade) {
        var c=autorizar(conta,vinculo,unidade,false);
        int ok=db.sql("""
            UPDATE labs.recepcao_conversa SET nao_lidas=0
            WHERE organizacao_id=? AND unidade_id=? AND id=?
            """).params(c.organizacaoId(),unidade,id).update();
        if (ok==0) throw new Falha(NOT_FOUND,"Conversa não encontrada.");
        return listarMensagensInterno(c.organizacaoId(),unidade,id);
    }

    private List<MensagemItem> listarMensagensInterno(UUID org,UUID unidade,UUID conversaId) {
        return db.sql("""
            SELECT m.id,m.direcao,m.origem,coalesce(p.nome,'') AS autor_nome,m.tipo,m.conteudo,m.instante
            FROM labs.recepcao_mensagem m
            LEFT JOIN admin.vinculo v ON v.id=m.autor_vinculo_id
            LEFT JOIN admin.pessoa p ON p.id=v.pessoa_id
            WHERE m.organizacao_id=? AND m.unidade_id=? AND m.conversa_id=?
            ORDER BY m.id ASC LIMIT 200
            """).params(org,unidade,conversaId).query(MensagemItem.class).list();
    }

    private void anexarMensagemHumana(UUID org,UUID unidade,UUID conversaId,UUID vinculoId,
                                      String origem,String conteudo,Config cfg) {
        record ConvMeta(String canal,String telefone) {}
        var meta=db.sql("SELECT canal,telefone FROM labs.recepcao_conversa WHERE organizacao_id=? AND unidade_id=? AND id=?")
            .params(org,unidade,conversaId).query(ConvMeta.class).optional().orElse(null);
        String previa=conteudo.length()>220 ? conteudo.substring(0,220)+"…" : conteudo;
        db.sql("""
            INSERT INTO labs.recepcao_mensagem(organizacao_id,unidade_id,conversa_id,direcao,origem,autor_vinculo_id,tipo,conteudo)
            VALUES (?,?,?,'SAIDA',?,?,'TEXTO',?)
            """).params(org,unidade,conversaId,origem,vinculoId,conteudo).update();
        OffsetDateTime pausaAte=OffsetDateTime.now().plusHours(cfg.pausaIaHoras());
        db.sql("""
            UPDATE labs.recepcao_conversa SET modo='HUMANO_ATIVO',atendente_vinculo_id=?,nao_lidas=0,
                pausada_ate=?,ultima_mensagem_em=clock_timestamp(),ultima_previa=?,revisao=revisao+1
            WHERE organizacao_id=? AND unidade_id=? AND id=?
            """).params(vinculoId,pausaAte,previa,org,unidade,conversaId).update();
        if (meta!=null && "WHATSAPP".equals(meta.canal()) && "HUMANO_PAINEL".equals(origem)) {
            whatsApp.enviarTexto(cfg.whatsappPhoneNumberId(),meta.telefone(),conteudo);
        }
    }

    @PostMapping("/conversas")
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public RespostaConversa gerenciarConversa(@AuthenticationPrincipal PortalCliente.Conta conta,
                                              @PathVariable UUID vinculo,@RequestBody PedidoConversa p) {
        exigir(p!=null && p.unidade()!=null,"Informe a unidade.");
        var c=autorizar(conta,vinculo,p.unidade(),false);
        var cfg=carregarConfig(c.organizacaoId(),p.unidade());
        String acao=opcional(p.acao(),30).toLowerCase(Locale.ROOT);
        switch (acao) {
            case "simular_paciente" -> {
                FotoValidada foto=p.anexo()==null ? null : validarAnexo(p.anexo());
                byte[] audioBytes=p.audio()==null ? null : decodificarAudio(p.audio());
                String textoMsg=opcional(p.conteudo(),2000);
                exigir(!textoMsg.isEmpty() || foto!=null || audioBytes!=null,
                    "Informe uma mensagem, uma foto de requisição ou um áudio.");
                UUID convId=p.id();
                if (convId==null) {
                    String tel=texto(p.telefone(),30);
                    String nome=opcional(p.contatoNome(),160);
                    String prev=textoMsg.isEmpty() ? (foto!=null?"[Foto enviada]":"[Áudio enviado]") : textoMsg;
                    convId=db.sql("""
                        INSERT INTO labs.recepcao_conversa(organizacao_id,unidade_id,canal,telefone,contato_nome,modo,nao_lidas,ultima_previa)
                        VALUES (?,?,'SIMULADOR',?,?,'IA_ATIVA',0,?) RETURNING id
                        """).params(c.organizacaoId(),p.unidade(),tel,nome,prev.length()>220?prev.substring(0,220):prev)
                        .query(UUID.class).single();
                }
                return executarTurnoPaciente(c.organizacaoId(),p.unidade(),c.vinculoId(),convId,cfg,
                    null,textoMsg,foto,audioBytes,p.audio()==null?null:p.audio().nome(),
                    p.audio()==null?null:p.audio().tipo(),false);
            }
            case "enviar_humano","simular_celular" -> {
                exigir(p.id()!=null,"Informe a conversa.");
                String msg=texto(p.conteudo(),2000);
                String origem="simular_celular".equals(acao) ? "HUMANO_CELULAR" : "HUMANO_PAINEL";
                boolean existe=db.sql("SELECT EXISTS(SELECT 1 FROM labs.recepcao_conversa WHERE organizacao_id=? AND unidade_id=? AND id=?)")
                    .params(c.organizacaoId(),p.unidade(),p.id()).query(Boolean.class).single();
                if (!existe) throw new Falha(NOT_FOUND,"Conversa não encontrada.");
                anexarMensagemHumana(c.organizacaoId(),p.unidade(),p.id(),c.vinculoId(),origem,msg,cfg);
                long rev=db.sql("SELECT revisao FROM labs.recepcao_conversa WHERE organizacao_id=? AND unidade_id=? AND id=?")
                    .params(c.organizacaoId(),p.unidade(),p.id()).query(Long.class).single();
                registrarEvento(c.organizacaoId(),p.unidade(),c.vinculoId(),"conversa",p.id(),
                    "HUMANO_CELULAR".equals(origem)?"Resposta no celular pausou IA (Coexistence)":"Resposta humana enviada no chat",rev,"");
                return new RespostaConversa(p.id(),"HUMANO_ATIVO","",rev,null,"",false);
            }
            case "assumir","devolver_ia","encerrar","transferir" -> {
                exigir(p.id()!=null && p.revisao()!=null,"Informe a conversa e a revisão.");
                String novoModo=switch (acao) {
                    case "assumir" -> "HUMANO_ATIVO";
                    case "devolver_ia" -> "IA_ATIVA";
                    case "transferir" -> "AGUARDANDO_HUMANO";
                    default -> "ENCERRADA";
                };
                String motivo="transferir".equals(acao) ? opcional(p.motivo(),240) : "";
                UUID atendente="assumir".equals(acao) ? c.vinculoId() : null;
                OffsetDateTime pausadaAte="assumir".equals(acao) ? OffsetDateTime.now().plusHours(cfg.pausaIaHoras()) : null;
                int n=db.sql("""
                    UPDATE labs.recepcao_conversa SET modo=?,motivo_transferencia=?,pausada_ate=?,
                        atendente_vinculo_id=CASE WHEN ?='HUMANO_ATIVO' THEN ? WHEN ?='IA_ATIVA' THEN NULL ELSE atendente_vinculo_id END,
                        nao_lidas=CASE WHEN ?='HUMANO_ATIVO' THEN 0 ELSE nao_lidas END,
                        revisao=revisao+1
                    WHERE organizacao_id=? AND unidade_id=? AND id=? AND revisao=?
                    """).params(novoModo,motivo,pausadaAte,novoModo,atendente,novoModo,novoModo,
                    c.organizacaoId(),p.unidade(),p.id(),p.revisao()).update();
                if (n==0) throw new Falha(CONFLICT,"Conversa alterada por outra atendente. Atualize o chat.");
                registrarEvento(c.organizacaoId(),p.unidade(),c.vinculoId(),"conversa",p.id(),
                    "Modo da conversa alterado para "+novoModo,p.revisao()+1,"");
                return new RespostaConversa(p.id(),novoModo,"",p.revisao()+1,null,"",false);
            }
            default -> throw new Falha(BAD_REQUEST,"Ação inválida para conversa.");
        }
    }

    /** Entrada oficial do Webhook Meta WhatsApp Cloud API (mensagens do paciente). */
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    boolean processarMensagemWebhook(String phoneNumberId,String telefone,String contatoNome,
                                     String wamid,String tipo,String textoMsg,String mediaId) {
        var alvo=localizarUnidadePorPhoneId(phoneNumberId);
        if (alvo==null) return false;
        if (wamid!=null && !wamid.isEmpty() && wamidJaRegistrado(alvo.organizacaoId(),wamid)) return false;

        var cfg=carregarConfig(alvo.organizacaoId(),alvo.unidadeId());
        if ("DESATIVADO".equals(cfg.modoWhatsapp())) return false;

        UUID convId=obterOuCriarConversaWhatsApp(alvo.organizacaoId(),alvo.unidadeId(),telefone,contatoNome);
        FotoValidada foto=null;
        byte[] audioBytes=null;
        String audioMime=null;
        if ("image".equals(tipo) && mediaId!=null && !mediaId.isEmpty()) {
            var midia=whatsApp.baixarMidia(mediaId);
            if (midia!=null && TIPOS_FOTO.contains(midia.mimeType()) && assinaturaValida(midia.mimeType(),midia.dados())
                    && midia.dados().length<=MAX_FOTO_BYTES) {
                foto=new FotoValidada("REQUISICAO",midia.mimeType(),"whatsapp."+midia.mimeType().substring(midia.mimeType().indexOf('/')+1),
                    "NAO_AVALIADA",midia.dados());
            }
        } else if ("audio".equals(tipo) && mediaId!=null && !mediaId.isEmpty()) {
            var midia=whatsApp.baixarMidia(mediaId);
            if (midia!=null && midia.dados().length<=MAX_AUDIO_BYTES) {
                audioBytes=midia.dados();
                audioMime=midia.mimeType();
            }
        }
        String msgFinal=(textoMsg==null ? "" : textoMsg.trim());
        if (msgFinal.isEmpty() && foto==null && audioBytes==null) {
            msgFinal="[Mensagem tipo "+tipo+" recebida via WhatsApp]";
        }
        var resp=executarTurnoPaciente(alvo.organizacaoId(),alvo.unidadeId(),null,convId,cfg,
            wamid,msgFinal,foto,audioBytes,"whatsapp.ogg",audioMime,true);
        if (resp.respostaIa()!=null && !resp.respostaIa().isBlank()) {
            whatsApp.enviarTexto(phoneNumberId,telefone,resp.respostaIa());
        }
        return true;
    }

    /** Entrada oficial Coexistence (smb_message_echoes): pausa a IA quando a recepção responde pelo celular. */
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    boolean processarEcoCelularWebhook(String phoneNumberId,String telefone,String wamid,String textoMsg) {
        var alvo=localizarUnidadePorPhoneId(phoneNumberId);
        if (alvo==null) return false;
        if (wamid!=null && !wamid.isEmpty() && wamidJaRegistrado(alvo.organizacaoId(),wamid)) return false;

        var cfg=carregarConfig(alvo.organizacaoId(),alvo.unidadeId());
        if ("DESATIVADO".equals(cfg.modoWhatsapp())) return false;

        UUID convId=obterOuCriarConversaWhatsApp(alvo.organizacaoId(),alvo.unidadeId(),telefone,"");
        String body=(textoMsg==null || textoMsg.isBlank()) ? "[Mensagem enviada pelo WhatsApp Business App]" : textoMsg;
        String previa=body.length()>220 ? body.substring(0,220)+"…" : body;
        db.sql("""
            INSERT INTO labs.recepcao_mensagem(organizacao_id,unidade_id,conversa_id,direcao,origem,tipo,conteudo,wamid)
            VALUES (?,?,?,'SAIDA','HUMANO_CELULAR','TEXTO',?,?)
            """).params(alvo.organizacaoId(),alvo.unidadeId(),convId,body,wamid==null||wamid.isEmpty()?null:wamid).update();
        OffsetDateTime pausaAte=OffsetDateTime.now().plusHours(cfg.pausaIaHoras());
        long rev=db.sql("""
            UPDATE labs.recepcao_conversa SET modo='HUMANO_ATIVO',pausada_ate=?,nao_lidas=0,
                ultima_mensagem_em=clock_timestamp(),ultima_previa=?,revisao=revisao+1
            WHERE organizacao_id=? AND unidade_id=? AND id=? RETURNING revisao
            """).params(pausaAte,previa,alvo.organizacaoId(),alvo.unidadeId(),convId).query(Long.class).single();
        registrarEvento(alvo.organizacaoId(),alvo.unidadeId(),null,"conversa",convId,
            "Eco do celular (Coexistence) pausou IA",rev,"");
        return true;
    }

    private UnidadeAlvo localizarUnidadePorPhoneId(String phoneNumberId) {
        return db.sql("""
            SELECT organizacao_id,unidade_id FROM labs.recepcao_config
            WHERE whatsapp_phone_number_id=? AND modo_whatsapp<>'DESATIVADO'
            """).param(phoneNumberId).query(UnidadeAlvo.class).optional().orElse(null);
    }

    private boolean wamidJaRegistrado(UUID org,String wamid) {
        return db.sql("SELECT EXISTS(SELECT 1 FROM labs.recepcao_mensagem WHERE organizacao_id=? AND wamid=?)")
            .params(org,wamid).query(Boolean.class).single();
    }

    private UUID obterOuCriarConversaWhatsApp(UUID org,UUID unidade,String telefone,String contatoNome) {
        var existente=db.sql("""
            SELECT id FROM labs.recepcao_conversa
            WHERE organizacao_id=? AND unidade_id=? AND telefone=? AND canal='WHATSAPP' AND modo<>'ENCERRADA'
            ORDER BY ultima_mensagem_em DESC LIMIT 1
            """).params(org,unidade,telefone).query(UUID.class).optional();
        if (existente.isPresent()) return existente.get();
        return db.sql("""
            INSERT INTO labs.recepcao_conversa(organizacao_id,unidade_id,canal,telefone,contato_nome,modo,nao_lidas,ultima_previa)
            VALUES (?,?,'WHATSAPP',?,?,'IA_ATIVA',0,'') RETURNING id
            """).params(org,unidade,telefone,opcional(contatoNome,160)).query(UUID.class).single();
    }

    private RespostaConversa executarTurnoPaciente(UUID org,UUID unidade,UUID vinculoOperador,UUID convId,
                                                   Config cfg,String wamid,String textoEntrada,
                                                   FotoValidada foto,byte[] audioBytes,String audioNome,
                                                   String audioMime,boolean viaWebhook) {
        record ConvEstado(String modo,String telefone,String contatoNome,String rascunhoJson,
                          UUID marcacaoId,OffsetDateTime pausadaAte) {}
        var estado=db.sql("""
            SELECT modo,telefone,contato_nome,rascunho_json::text AS rascunho_json,marcacao_id,pausada_ate
            FROM labs.recepcao_conversa WHERE organizacao_id=? AND unidade_id=? AND id=?
            """).params(org,unidade,convId).query(ConvEstado.class).optional()
            .orElseThrow(()->new Falha(NOT_FOUND,"Conversa não encontrada."));

        // 1) Se veio áudio, transcrever via OpenAI Audio
        String transcricao="";
        String msgTipo="TEXTO";
        String conteudoGravado=textoEntrada;
        if (audioBytes!=null) {
            msgTipo="AUDIO";
            transcricao=ia.transcreverAudio(org,unidade,cfg,audioBytes,audioNome,audioMime);
            conteudoGravado=transcricao.isEmpty()
                ? (textoEntrada.isEmpty() ? "[Áudio recebido · transcrição indisponível]" : textoEntrada)
                : "[Áudio transcrito] "+transcricao;
        }

        // 2) Se veio foto, analisar via OpenAI Vision e salvar no anexo de rascunho
        RecepcaoIA.ExtracaoDocumento extracao=null;
        if (foto!=null) {
            msgTipo="IMAGEM";
            extracao=ia.analisarImagem(org,unidade,cfg,foto.dados(),foto.tipo());
            db.sql("""
                INSERT INTO labs.recepcao_anexo_rascunho(organizacao_id,unidade_id,conversa_id,categoria,nome,tipo,dados,legibilidade,extracao_json,wamid)
                VALUES (?,?,?,?,?,?,?,?,CAST(? AS jsonb),?)
                """).params(org,unidade,convId,extracao.categoria(),foto.nome(),foto.tipo(),foto.dados(),
                extracao.legibilidade(),escreverJson(extracao),wamid==null||wamid.isEmpty()?null:wamid).update();
            if (conteudoGravado.isEmpty()) {
                conteudoGravado="[Foto "+extracao.categoria()+" · "+extracao.legibilidade()+"]";
            }
        }

        // 3) Gravar mensagem de entrada do paciente (com idempotência wamid se houver)
        db.sql("""
            INSERT INTO labs.recepcao_mensagem(organizacao_id,unidade_id,conversa_id,direcao,origem,tipo,conteudo,wamid)
            VALUES (?,?,?,'ENTRADA','PACIENTE',?,?,?)
            """).params(org,unidade,convId,msgTipo,conteudoGravado,wamid==null||wamid.isEmpty()?null:wamid).update();

        // 4) Verificar se a IA está pausada (Coexistence celular ou atendente no painel)
        String modoAtual=estado.modo();
        boolean pausaExpirada="HUMANO_ATIVO".equals(modoAtual) && estado.pausadaAte()!=null
            && estado.pausadaAte().isBefore(OffsetDateTime.now());
        if (pausaExpirada) modoAtual="IA_ATIVA";

        var rascunho=lerMapa(estado.rascunhoJson());
        if (extracao!=null) mesclarExtracaoNoRascunho(rascunho,extracao);
        if (!estado.contatoNome().isBlank() && !rascunho.containsKey("pacienteNome")) {
            rascunho.put("pacienteNome",estado.contatoNome());
        }
        if (!estado.telefone().isBlank() && !rascunho.containsKey("celular")) {
            rascunho.put("celular",estado.telefone());
        }

        String respostaIa="";
        String novoModo=modoAtual;
        String motivoTransf="";
        UUID marcacaoCriada=estado.marcacaoId();
        boolean usouOpenAi=false;

        if (cfg.iaAtiva() && "IA_ATIVA".equals(modoAtual)) {
            var catalogo=db.sql("""
                SELECT id,codigo,nome,sinonimos,preco_centavos,jejum_horas,preparo,ativo,revisao
                FROM labs.recepcao_preco_exame WHERE organizacao_id=? AND unidade_id=? AND ativo
                """).params(org,unidade).query(PrecoExame.class).list();
            var agendaProx=new LinkedHashMap<LocalDate,List<HorarioSlot>>();
            LocalDate hoje=LocalDate.now();
            for (int d=0;d<4;d++) {
                LocalDate dia=hoje.plusDays(d);
                agendaProx.put(dia,calcularAgenda(org,unidade,dia,cfg));
            }
            var historico=listarMensagensInterno(org,unidade,convId);
            String textoParaIa=transcricao.isEmpty() ? conteudoGravado : transcricao;

            int totalAnexos=db.sql("""
                SELECT count(*)::int FROM labs.recepcao_anexo_rascunho
                WHERE organizacao_id=? AND unidade_id=? AND conversa_id=?
                """).params(org,unidade,convId).query(Integer.class).single();

            var decisao=ia.conduzirTurno(org,unidade,cfg,catalogo,agendaProx,rascunho,totalAnexos,historico,textoParaIa,extracao);
            usouOpenAi="OPENAI_CHAT".equals(decisao.motor());
            respostaIa=decisao.resposta();
            mesclarDadosNoRascunho(rascunho,decisao.dadosExtraidos());

            // Autocompletar endereço e IBGE se houver CEP novo sem endereço
            enriquecerCepNoRascunho(rascunho);

            // Guardrail determinístico: nunca aceitar convênio bloqueado na finalização
            String modRasc=stringCampo(rascunho,"modalidade").toUpperCase(Locale.ROOT);
            String convRasc=stringCampo(rascunho,"convenioNome");
            if ("CONVENIO".equals(modRasc) && convenioBloqueado(cfg,convRasc)) {
                rascunho.remove("modalidade");
                rascunho.remove("convenioNome");
                if (!cfg.mensagemBloqueioConvenio().isBlank()) respostaIa=cfg.mensagemBloqueioConvenio();
            } else if (decisao.finalizarMarcacao() && marcacaoCriada==null) {
                marcacaoCriada=tentarFinalizarMarcacaoDoRascunho(org,unidade,vinculoOperador,convId,cfg,rascunho);
                if (marcacaoCriada==null) {
                    respostaIa="Esse horário acabou de preencher ou faltou algum dado obrigatório (nome, modalidade, data e horário da manhã). Pode confirmar outro horário livre da manhã?";
                }
            }

            if (decisao.transferirHumano()) {
                novoModo="AGUARDANDO_HUMANO";
                motivoTransf=decisao.motivoTransferencia().isBlank() ? "Transferido pela IA para a recepção" : decisao.motivoTransferencia();
            }
            if (!respostaIa.isBlank()) {
                db.sql("""
                    INSERT INTO labs.recepcao_mensagem(organizacao_id,unidade_id,conversa_id,direcao,origem,tipo,conteudo)
                    VALUES (?,?,?,'SAIDA','IA','TEXTO',?)
                    """).params(org,unidade,convId,respostaIa).update();
            }
        }

        String previa=respostaIa.isEmpty() ? conteudoGravado : respostaIa;
        if (previa.length()>220) previa=previa.substring(0,220)+"…";
        long rev=db.sql("""
            UPDATE labs.recepcao_conversa SET modo=?,motivo_transferencia=CASE WHEN ?='' THEN motivo_transferencia ELSE ? END,
                rascunho_json=CAST(? AS jsonb),marcacao_id=coalesce(?,marcacao_id),
                nao_lidas=nao_lidas+1,ultima_mensagem_em=clock_timestamp(),ultima_previa=?,revisao=revisao+1
            WHERE organizacao_id=? AND unidade_id=? AND id=? RETURNING revisao
            """).params(novoModo,motivoTransf,motivoTransf,escreverJson(rascunho),marcacaoCriada,previa,
            org,unidade,convId).query(Long.class).single();

        String acaoEv=marcacaoCriada!=null && estado.marcacaoId()==null ? "Marcação criada automaticamente pela IA"
            : "AGUARDANDO_HUMANO".equals(novoModo) ? "Conversa transferida para recepção"
            : viaWebhook ? "Mensagem recebida via WhatsApp" : "Mensagem simulada recebida";
        registrarEvento(org,unidade,vinculoOperador,"conversa",convId,acaoEv,rev,"");
        return new RespostaConversa(convId,novoModo,respostaIa,rev,marcacaoCriada,transcricao,usouOpenAi);
    }

    private void mesclarExtracaoNoRascunho(Map<String,Object> rascunho,RecepcaoIA.ExtracaoDocumento ex) {
        if (ex.campos()!=null) {
            for (var e : ex.campos().entrySet()) {
                if (e.getValue()!=null && !String.valueOf(e.getValue()).isBlank()) {
                    rascunho.put(e.getKey(),e.getValue());
                }
            }
        }
        if (ex.exames()!=null && !ex.exames().isEmpty()) {
            var existentes=extrairListaExames(rascunho);
            var nomes=new HashSet<String>();
            for (var it : existentes) nomes.add(it.nome().toLowerCase(Locale.ROOT));
            for (var novo : ex.exames()) {
                if (nomes.add(novo.nome().toLowerCase(Locale.ROOT))) existentes.add(novo);
            }
            rascunho.put("exames",existentes);
        }
    }

    private void mesclarDadosNoRascunho(Map<String,Object> rascunho,Map<String,Object> novos) {
        if (novos==null || novos.isEmpty()) return;
        for (var e : novos.entrySet()) {
            Object v=e.getValue();
            if (v==null) continue;
            if (v instanceof String s && s.isBlank()) continue;
            if ("triagem".equals(e.getKey()) && v instanceof Map<?,?> m) {
                @SuppressWarnings("unchecked")
                var atual=(Map<String,Object>)(rascunho.get("triagem") instanceof Map ? new LinkedHashMap<>((Map<String,Object>)rascunho.get("triagem")) : new LinkedHashMap<>());
                m.forEach((tk,tv)->{ if (tv!=null && !String.valueOf(tv).isBlank()) atual.put(String.valueOf(tk),tv); });
                rascunho.put("triagem",atual);
            } else {
                rascunho.put(e.getKey(),v);
            }
        }
    }

    private void enriquecerCepNoRascunho(Map<String,Object> rascunho) {
        String cep=stringCampo(rascunho,"cep");
        if (cep.isEmpty() || !stringCampo(rascunho,"endereco").isEmpty()) return;
        var res=ia.consultarCep(cep);
        if (res==null) return;
        rascunho.put("cep",res.cep());
        if (!res.endereco().isEmpty()) rascunho.put("endereco",res.endereco());
        if (!res.bairro().isEmpty()) rascunho.put("bairro",res.bairro());
        if (!res.cidade().isEmpty()) rascunho.put("cidade",res.cidade());
        if (!res.uf().isEmpty()) rascunho.put("uf",res.uf());
        if (!res.codIbge().isEmpty()) rascunho.put("codIbge",res.codIbge());
    }

    private UUID tentarFinalizarMarcacaoDoRascunho(UUID org,UUID unidade,UUID criadoPor,UUID convId,
                                                   Config cfg,Map<String,Object> r) {
        try {
            String mod=stringCampo(r,"modalidade").toUpperCase(Locale.ROOT);
            String nome=stringCampo(r,"pacienteNome");
            LocalDate data=parseDataOpcional(stringCampo(r,"dataAgendada"));
            LocalTime hora=parseHoraOpcional(stringCampo(r,"horaAgendada"));
            if (!MODALIDADES.contains(mod) || nome.isEmpty() || data==null || hora==null) return null;

            record DraftAnexo(String categoria,String nome,String tipo,String legibilidade,byte[] dados) {}
            var draftFotos=db.sql("""
                SELECT categoria,nome,tipo,legibilidade,dados FROM labs.recepcao_anexo_rascunho
                WHERE organizacao_id=? AND unidade_id=? AND conversa_id=? ORDER BY criado_em ASC LIMIT 6
                """).params(org,unidade,convId).query(DraftAnexo.class).list().stream()
                .map(a->new FotoValidada(a.categoria(),a.tipo(),a.nome(),a.legibilidade(),a.dados())).toList();

            @SuppressWarnings("unchecked")
            Map<String,Object> tri=r.get("triagem") instanceof Map ? (Map<String,Object>)r.get("triagem") : Map.of();
            var pedido=new PedidoMarcacao(
                "criar",UUID.randomUUID(),unidade,null,null,convId,
                mod,stringCampo(r,"convenioNome"),stringCampo(r,"carteiraNumero"),stringCampo(r,"carteiraValidade"),
                stringCampo(r,"guiaNumero"),stringCampo(r,"guiaAutorizacao"),data,hora,
                Boolean.TRUE.equals(r.get("coletaDomiciliar")),Boolean.TRUE.equals(r.get("urgente")),
                nome,stringCampo(r,"nomeSocial"),stringCampo(r,"cpf"),parseDataOpcional(stringCampo(r,"dataNascimento")),
                stringCampo(r,"sexoBiologico"),stringCampo(r,"nomeMae"),stringCampo(r,"responsavel"),
                stringCampo(r,"rgNumero"),stringCampo(r,"rgEmissor"),stringCampo(r,"cns"),
                stringCampo(r,"racaCor"),stringCampo(r,"etnia"),stringCampo(r,"celular"),true,
                stringCampo(r,"email"),"WHATSAPP",stringCampo(r,"cep"),stringCampo(r,"endereco"),
                stringCampo(r,"numero"),stringCampo(r,"complemento"),stringCampo(r,"bairro"),
                stringCampo(r,"cidade"),stringCampo(r,"uf"),stringCampo(r,"codIbge"),
                stringCampo(r,"medicoNome"),stringCampo(r,"medicoCrm"),stringCampo(r,"solicitante"),
                parseDataOpcional(stringCampo(r,"dataRequisicao")),stringCampo(r,"cid"),
                extrairListaExames(r),null,tri,true,null,null,null,null
            );
            return inserirMarcacaoInterna(org,unidade,criadoPor,cfg,pedido,draftFotos);
        } catch (Exception e) {
            return null;
        }
    }

    private List<ExameItem> extrairListaExames(Map<String,Object> r) {
        Object raw=r.get("exames");
        if (raw==null) return new ArrayList<>();
        try {
            return new ArrayList<>(json.convertValue(raw,new TypeReference<List<ExameItem>>() {}));
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private static String stringCampo(Map<String,Object> m,String chave) {
        Object v=m.get(chave);
        return v==null ? "" : String.valueOf(v).trim();
    }

    private static LocalDate parseDataOpcional(String s) {
        if (s==null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim()); } catch (Exception e) { return null; }
    }

    private static LocalTime parseHoraOpcional(String s) {
        if (s==null || s.isBlank()) return null;
        try { return LocalTime.parse(s.trim().length()==5 ? s.trim() : s.trim().substring(0,5)); } catch (Exception e) { return null; }
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<Map<String,String>> duplicado() {
        return ResponseEntity.status(CONFLICT).body(Map.of("erro","Registro duplicado ou já enviado. Atualize a tela."));
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> falha(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));
    }
}
