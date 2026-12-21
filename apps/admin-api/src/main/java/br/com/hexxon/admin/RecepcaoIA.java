package br.com.hexxon.admin;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class RecepcaoIA {
    private static final Pattern CEP_DIGITOS=Pattern.compile("\\b(\\d{5})-?(\\d{3})\\b");
    private static final Pattern CPF_DIGITOS=Pattern.compile("\\b(\\d{3}\\.?\\d{3}\\.?\\d{3}-?\\d{2})\\b");
    private static final Pattern HORA_REGEX=Pattern.compile("\\b(0[7-9]|1[0-1]):(00|10|15|20|30|40|45|50)\\b");
    private static final DateTimeFormatter HORA_FMT=DateTimeFormatter.ofPattern("HH:mm");
    private static final Set<String> CATEGORIAS=Set.of("REQUISICAO","CARTEIRINHA","CARTAO_SUS","DOCUMENTO","OUTRO");
    private static final Set<String> LEGIBILIDADES=Set.of("NAO_AVALIADA","LEGIVEL","DUVIDOSA","ILEGIVEL");
    private static final int MAX_AUDIO_BYTES=10*1024*1024;

    private final ObjectMapper json;
    private final JdbcClient db;
    private final HttpClient http;
    private final String apiKey;
    private final String openaiBaseUrl;
    private final String cepBaseUrl;

    RecepcaoIA(ObjectMapper json,JdbcClient db,
               @Value("${HX_OPENAI_API_KEY:}") String apiKey,
               @Value("${hexxon.openai.base-url:https://api.openai.com/v1}") String openaiBaseUrl,
               @Value("${hexxon.cep.base-url:https://viacep.com.br/ws}") String cepBaseUrl) {
        this.json=json;
        this.db=db;
        this.apiKey=apiKey==null ? "" : apiKey.trim();
        this.openaiBaseUrl=openaiBaseUrl.replaceAll("/+$","");
        this.cepBaseUrl=cepBaseUrl.replaceAll("/+$","");
        this.http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    }

    boolean configurada() {
        return !apiKey.isBlank();
    }

    record EnderecoCep(String cep,String endereco,String bairro,String cidade,String uf,String codIbge) {}

    record ExtracaoDocumento(String categoria,String legibilidade,String motivoIlegibilidade,
                             Map<String,Object> campos,List<Recepcao.ExameItem> exames,String motor) {}

    record DecisaoTurno(String resposta,String intencao,boolean transferirHumano,String motivoTransferencia,
                        boolean finalizarMarcacao,Map<String,Object> dadosExtraidos,String motor) {}

    private record RespostaJson(JsonNode dados,int tokensEntrada,int tokensSaida) {}

    private void registrarConsumo(UUID org,UUID unidade,String canal,String modelo,int inTok,int outTok,int segAudio) {
        if (org==null || unidade==null || db==null) return;
        // Estimativa conservadora em micro-USD (1 USD = 1_000_000 micro-USD) para acompanhamento de custo por instituição.
        long microUsd=estimarMicroUsd(modelo,inTok,outTok,segAudio);
        db.sql("""
            INSERT INTO labs.recepcao_ia_consumo(organizacao_id,unidade_id,canal,provedor,modelo,
                tokens_entrada,tokens_saida,duracao_segundos,custo_estimado_microusd)
            VALUES (?,?,?,'openai',?,?,?,?,?)
            """).params(org,unidade,canal,modelo,Math.max(0,inTok),Math.max(0,outTok),
            Math.max(0,segAudio),Math.max(0L,microUsd)).update();
    }

    static long estimarMicroUsd(String modelo,int inTok,int outTok,int segAudio) {
        String m=modelo==null ? "" : modelo.toLowerCase(Locale.ROOT);
        if (segAudio>0 && (m.contains("transcribe") || m.contains("whisper"))) {
            // ~$0.003/min = 50 micro-USD/seg
            return Math.max(1L,segAudio)*50L;
        }
        if (m.contains("mini")) {
            // gpt-4.1-mini: ~$0.40/1M in (0.4 micro-USD/tok), ~$1.60/1M out (1.6 micro-USD/tok)
            return Math.round(inTok*0.4 + outTok*1.6);
        }
        // gpt-4.1 / gpt-4o: ~$2.00/1M in (2.0 micro-USD/tok), ~$8.00/1M out (8.0 micro-USD/tok)
        return Math.round(inTok*2.0 + outTok*8.0);
    }

    EnderecoCep consultarCep(String cepBruto) {
        if (cepBruto==null) return null;
        String digitos=cepBruto.replaceAll("\\D","");
        if (!digitos.matches("\\d{8}")) return null;
        try {
            var req=HttpRequest.newBuilder(URI.create(cepBaseUrl+"/"+digitos+"/json/"))
                .timeout(Duration.ofSeconds(4)).GET().build();
            var resp=http.send(req,HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode()<200 || resp.statusCode()>=300) return null;
            JsonNode root=json.readTree(resp.body());
            if (root.path("erro").asBoolean(false)) return null;
            String cepFmt=digitos.substring(0,5)+"-"+digitos.substring(5);
            return new EnderecoCep(
                cepFmt,
                root.path("logradouro").asText("").trim(),
                root.path("bairro").asText("").trim(),
                root.path("localidade").asText("").trim(),
                root.path("uf").asText("").trim().toUpperCase(Locale.ROOT),
                root.path("ibge").asText("").trim()
            );
        } catch (Exception e) {
            return null;
        }
    }

    ExtracaoDocumento analisarImagem(UUID org,UUID unidade,Recepcao.Config cfg,byte[] dados,String mimeType) {
        if (!configurada() || dados==null || dados.length==0) {
            return new ExtracaoDocumento("REQUISICAO","NAO_AVALIADA","",Map.of(),List.of(),"LOCAL_FALLBACK");
        }
        String modelo=cfg.openaiModeloVisao().isBlank()?"gpt-4.1":cfg.openaiModeloVisao();
        try {
            String dataUri="data:"+mimeType+";base64,"+Base64.getEncoder().encodeToString(dados);
            String prompt="""
                Você é um especialista de triagem documental para recepção de laboratório clínico (CompuLab).
                Analise a imagem enviada pelo paciente e retorne EXCLUSIVAMENTE um JSON válido com:
                {
                  "categoria": "REQUISICAO" | "CARTEIRINHA" | "CARTAO_SUS" | "DOCUMENTO" | "OUTRO",
                  "legibilidade": "LEGIVEL" | "DUVIDOSA" | "ILEGIVEL",
                  "motivoIlegibilidade": "string curta se DUVIDOSA ou ILEGIVEL, senao vazio",
                  "campos": {
                    "pacienteNome": "", "cpf": "", "dataNascimento": "YYYY-MM-DD ou vazio",
                    "nomeMae": "", "cns": "", "convenioNome": "", "carteiraNumero": "",
                    "carteiraValidade": "", "guiaNumero": "", "guiaAutorizacao": "",
                    "medicoNome": "", "medicoCrm": "", "solicitante": "", "cid": ""
                  },
                  "exames": [{"nome": "nome do exame", "codigo": "", "confiancaIa": "ALTA"|"MEDIA"|"BAIXA"}]
                }
                Regras estritas:
                - Nunca invente exames ou números ilegíveis. Se a foto estiver borrada, escura ou cortada, marque "ILEGIVEL".
                - Em letra manuscrita duvidosa, marque confiancaIa="BAIXA" e legibilidade="DUVIDOSA".
                """;
            var body=Map.of(
                "model",modelo,
                "temperature",0.0,
                "response_format",Map.of("type","json_object"),
                "messages",List.of(
                    Map.of("role","system","content",prompt),
                    Map.of("role","user","content",List.of(
                        Map.of("type","text","text","Analise este documento enviado pelo paciente para agendamento no laboratório."),
                        Map.of("type","image_url","image_url",Map.of("url",dataUri,"detail","high"))
                    ))
                )
            );
            var res=chamarChatJson(body,Duration.ofSeconds(30));
            if (res==null) return new ExtracaoDocumento("REQUISICAO","NAO_AVALIADA","",Map.of(),List.of(),"OPENAI_ERRO");
            registrarConsumo(org,unidade,"recepcao_whatsapp_visao",modelo,res.tokensEntrada(),res.tokensSaida(),0);
            JsonNode out=res.dados();
            String cat=out.path("categoria").asText("REQUISICAO").toUpperCase(Locale.ROOT);
            if (!CATEGORIAS.contains(cat)) cat="REQUISICAO";
            String leg=out.path("legibilidade").asText("DUVIDOSA").toUpperCase(Locale.ROOT);
            if (!LEGIBILIDADES.contains(leg)) leg="DUVIDOSA";
            String motivo=out.path("motivoIlegibilidade").asText("").trim();
            Map<String,Object> campos=new LinkedHashMap<>();
            if (out.path("campos").isObject()) {
                out.path("campos").fields().forEachRemaining(e->{
                    String v=e.getValue().asText("").trim();
                    if (!v.isEmpty()) campos.put(e.getKey(),v);
                });
            }
            var exames=new ArrayList<Recepcao.ExameItem>();
            if (out.path("exames").isArray()) {
                for (JsonNode ex : out.path("exames")) {
                    String n=ex.path("nome").asText("").trim();
                    if (n.isEmpty()) continue;
                    String c=ex.path("codigo").asText("").trim();
                    String conf=ex.path("confiancaIa").asText("MEDIA").toUpperCase(Locale.ROOT);
                    if (!Set.of("ALTA","MEDIA","BAIXA").contains(conf)) conf="MEDIA";
                    exames.add(new Recepcao.ExameItem(n,c,null,conf,""));
                }
            }
            return new ExtracaoDocumento(cat,leg,motivo,campos,exames,"OPENAI_VISION");
        } catch (Exception e) {
            return new ExtracaoDocumento("REQUISICAO","NAO_AVALIADA","",Map.of(),List.of(),"OPENAI_ERRO");
        }
    }

    String transcreverAudio(UUID org,UUID unidade,Recepcao.Config cfg,byte[] dados,String nomeArquivo,String mimeType) {
        if (!configurada() || dados==null || dados.length==0 || dados.length>MAX_AUDIO_BYTES) return "";
        String modelo=cfg.openaiModeloAudio().isBlank() ? "gpt-4o-mini-transcribe" : cfg.openaiModeloAudio();
        try {
            String boundary="----HexxonBoundary"+UUID.randomUUID().toString().replace("-","");
            String nome=(nomeArquivo==null || nomeArquivo.isBlank()) ? "audio.ogg" : nomeArquivo.replace("\"","");
            String tipo=(mimeType==null || mimeType.isBlank()) ? "audio/ogg" : mimeType;
            var baos=new ByteArrayOutputStream();
            escreverCampoMultipart(baos,boundary,"model",modelo);
            escreverCampoMultipart(baos,boundary,"language","pt");
            baos.write(("--"+boundary+"\r\n").getBytes(StandardCharsets.UTF_8));
            baos.write(("Content-Disposition: form-data; name=\"file\"; filename=\""+nome+"\"\r\n").getBytes(StandardCharsets.UTF_8));
            baos.write(("Content-Type: "+tipo+"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            baos.write(dados);
            baos.write(("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8));

            var req=HttpRequest.newBuilder(URI.create(openaiBaseUrl+"/audio/transcriptions"))
                .timeout(Duration.ofSeconds(25))
                .header("Authorization","Bearer "+apiKey)
                .header("Content-Type","multipart/form-data; boundary="+boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(baos.toByteArray()))
                .build();
            var resp=http.send(req,HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode()<200 || resp.statusCode()>=300) return "";
            int segEstimados=Math.max(1,dados.length/4000);
            registrarConsumo(org,unidade,"recepcao_whatsapp_audio",modelo,0,0,segEstimados);
            return json.readTree(resp.body()).path("text").asText("").trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static void escreverCampoMultipart(ByteArrayOutputStream out,String boundary,String nome,String valor) throws Exception {
        out.write(("--"+boundary+"\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\""+nome+"\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write((valor+"\r\n").getBytes(StandardCharsets.UTF_8));
    }

    DecisaoTurno conduzirTurno(UUID org,UUID unidade,Recepcao.Config cfg,List<Recepcao.PrecoExame> precos,
                               Map<LocalDate,List<Recepcao.HorarioSlot>> agenda,
                               Map<String,Object> rascunhoAtual,int totalAnexos,
                               List<Recepcao.MensagemItem> historico,String mensagemAtual,
                               ExtracaoDocumento extracaoRecente) {
        if (configurada()) {
            var viaOpenAi=conduzirComOpenAi(org,unidade,cfg,precos,agenda,rascunhoAtual,totalAnexos,historico,mensagemAtual,extracaoRecente);
            if (viaOpenAi!=null) return viaOpenAi;
        }
        return avaliarDeterministico(cfg,precos,agenda,rascunhoAtual,totalAnexos,mensagemAtual,extracaoRecente);
    }

    private DecisaoTurno conduzirComOpenAi(UUID org,UUID unidade,Recepcao.Config cfg,List<Recepcao.PrecoExame> precos,
                                           Map<LocalDate,List<Recepcao.HorarioSlot>> agenda,
                                           Map<String,Object> rascunhoAtual,int totalAnexos,
                                           List<Recepcao.MensagemItem> historico,String mensagemAtual,
                                           ExtracaoDocumento extracaoRecente) {
        String modelo=cfg.openaiModeloChat().isBlank()?"gpt-4.1-mini":cfg.openaiModeloChat();
        try {
            var catalogoResumo=precos.stream().filter(Recepcao.PrecoExame::ativo).limit(120)
                .map(p->Map.of(
                    "codigo",p.codigo(),"nome",p.nome(),"sinonimos",p.sinonimos(),
                    "precoReais",String.format(Locale.US,"%.2f",p.precoCentavos()/100.0),
                    "jejumHoras",p.jejumHoras()==null?"":p.jejumHoras(),"preparo",p.preparo()
                )).toList();
            var agendaResumo=new LinkedHashMap<String,List<String>>();
            agenda.forEach((data,slots)->{
                var livres=slots.stream().filter(s->s.livres()>0).map(s->s.hora()+" ("+s.livres()+" livre)").toList();
                agendaResumo.put(data.toString(),livres);
            });
            String sistema="""
                Você é a recepcionista virtual do laboratório atendendo pacientes pelo WhatsApp em português do Brasil, de forma cordial, natural, clara e objetiva.
                Retorne EXCLUSIVAMENTE um JSON válido com esta estrutura:
                {
                  "resposta": "mensagem pronta para enviar ao paciente no WhatsApp",
                  "intencao": "MARCACAO_EXAME" | "ORCAMENTO" | "RESULTADO_LAUDO" | "DUVIDA_GERAL" | "HANDOFF_HUMANO",
                  "transferirHumano": false,
                  "motivoTransferencia": "",
                  "finalizarMarcacao": false,
                  "dadosExtraidos": {
                    "modalidade": "PARTICULAR"|"CONVENIO"|"SUS" (somente se informado),
                    "convenioNome": "", "carteiraNumero": "", "pacienteNome": "", "cpf": "",
                    "dataNascimento": "YYYY-MM-DD", "sexoBiologico": "M"|"F", "nomeMae": "",
                    "cns": "", "racaCor": "", "cep": "", "numero": "", "complemento": "",
                    "medicoNome": "", "medicoCrm": "", "dataAgendada": "YYYY-MM-DD",
                    "horaAgendada": "HH:mm", "coletaDomiciliar": false, "aceiteLgpd": true,
                    "exames": [{"nome": "", "codigo": ""}],
                    "triagem": {"medicamento": "", "horaUltimaRefeicao": "", "observacoes": ""}
                  }
                }
                REGRAS OBRIGATÓRIAS:
                1) Convênios bloqueados (%s): se o paciente citar algum deles, informe educadamente que não atendemos esse convênio (%s) e ofereça orçamento/atendimento Particular.
                2) SUS: solicite apenas foto nítida da requisição médica + foto/número do Cartão SUS (CNS), além de CPF, nome da mãe, nascimento, sexo, raça/cor e CEP + número.
                3) Orçamento Particular: use EXCLUSIVAMENTE os preços da tabela cadastrada abaixo. NUNCA invente preço de exame fora da tabela; se faltar algum exame, avise que a recepção confirmará. Sempre diga que o valor é estimativa sujeita à conferência da requisição.
                4) Resultados/laudos: oriente primeiro acessar %s usando login e senha do protocolo. Só defina transferirHumano=true em último caso (perda de senha, atraso ou erro). NUNCA invente resultado ou prazo clínico.
                5) Foto ilegível: se extracaoRecente indicar legibilidade="ILEGIVEL", peça educadamente outra foto nítida antes de prosseguir.
                6) Agenda da manhã: ofereça apenas horários livres da grade abaixo (%s às %s).
                7) finalizarMarcacao=true SOMENTE quando já houver modalidade válida, nome do paciente, dataAgendada, horaAgendada livre e aceite/ciência LGPD na conversa. Avise que a recepção conferirá os dados no CompuLab e enviará a confirmação final.
                8) Não faça interrogatório longo: peça 2 a 3 informações por vez em linguagem natural.
                """.formatted(
                cfg.conveniosBloqueados().isBlank()?"nenhum":cfg.conveniosBloqueados(),
                cfg.mensagemBloqueioConvenio(),
                cfg.portalResultadosUrl().isBlank()?"o portal de resultados do laboratório":cfg.portalResultadosUrl(),
                cfg.agendaInicio().format(HORA_FMT),
                cfg.agendaFim().format(HORA_FMT)
            );
            var contexto=new LinkedHashMap<String,Object>();
            contexto.put("hoje",LocalDate.now().toString());
            contexto.put("conveniosAceitos",cfg.conveniosAceitos());
            contexto.put("coletaDomiciliarAtiva",cfg.coletaDomiciliarAtiva());
            contexto.put("rascunhoAtual",rascunhoAtual);
            contexto.put("totalFotosAnexadas",totalAnexos);
            contexto.put("agendaManhaLivres",agendaResumo);
            contexto.put("tabelaParticular",catalogoResumo);
            if (extracaoRecente!=null) contexto.put("extracaoFotoRecente",extracaoRecente);

            var msgs=new ArrayList<Map<String,Object>>();
            msgs.add(Map.of("role","system","content",sistema+"\nCONTEXTO_ATUAL_JSON:\n"+json.writeValueAsString(contexto)));
            int start=Math.max(0,historico.size()-12);
            for (int i=start;i<historico.size();i++) {
                var h=historico.get(i);
                msgs.add(Map.of("role","ENTRADA".equals(h.direcao())?"user":"assistant","content",h.conteudo()));
            }
            msgs.add(Map.of("role","user","content",mensagemAtual));

            var body=Map.of(
                "model",modelo,
                "temperature",0.2,
                "response_format",Map.of("type","json_object"),
                "messages",msgs
            );
            var res=chamarChatJson(body,Duration.ofSeconds(25));
            if (res==null) return null;
            registrarConsumo(org,unidade,"recepcao_whatsapp_chat",modelo,res.tokensEntrada(),res.tokensSaida(),0);
            JsonNode out=res.dados();
            String resposta=out.path("resposta").asText("").trim();
            if (resposta.isEmpty()) return null;
            String intencao=out.path("intencao").asText("MARCACAO_EXAME").toUpperCase(Locale.ROOT);
            boolean transferir=out.path("transferirHumano").asBoolean(false);
            String motivo=out.path("motivoTransferencia").asText("").trim();
            boolean finalizar=out.path("finalizarMarcacao").asBoolean(false);
            Map<String,Object> dados=new LinkedHashMap<>();
            if (out.path("dadosExtraidos").isObject()) {
                dados=json.convertValue(out.path("dadosExtraidos"),new TypeReference<Map<String,Object>>() {});
            }
            return new DecisaoTurno(resposta,intencao,transferir,motivo,finalizar,dados,"OPENAI_CHAT");
        } catch (Exception e) {
            return null;
        }
    }

    private RespostaJson chamarChatJson(Map<String,Object> payload,Duration timeout) throws Exception {
        String bodyStr=json.writeValueAsString(payload);
        var req=HttpRequest.newBuilder(URI.create(openaiBaseUrl+"/chat/completions"))
            .timeout(timeout)
            .header("Authorization","Bearer "+apiKey)
            .header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString(bodyStr,StandardCharsets.UTF_8))
            .build();
        var resp=http.send(req,HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode()<200 || resp.statusCode()>=300) return null;
        JsonNode root=json.readTree(resp.body());
        String content=root.path("choices").path(0).path("message").path("content").asText("").trim();
        if (content.isEmpty()) return null;
        int inTok=root.path("usage").path("prompt_tokens").asInt(0);
        int outTok=root.path("usage").path("completion_tokens").asInt(0);
        return new RespostaJson(json.readTree(content),Math.max(0,inTok),Math.max(0,outTok));
    }

    private DecisaoTurno avaliarDeterministico(Recepcao.Config cfg,List<Recepcao.PrecoExame> precos,
                                               Map<LocalDate,List<Recepcao.HorarioSlot>> agenda,
                                               Map<String,Object> rascunhoAtual,int totalAnexos,
                                               String msg,ExtracaoDocumento extracaoRecente) {
        String low=msg.toLowerCase(Locale.ROOT);
        var extraidos=new LinkedHashMap<String,Object>();

        var mCpf=CPF_DIGITOS.matcher(msg);
        if (mCpf.find()) extraidos.put("cpf",mCpf.group(1));
        var mCep=CEP_DIGITOS.matcher(msg);
        if (mCep.find()) extraidos.put("cep",mCep.group(1)+"-"+mCep.group(2));
        var mHora=HORA_REGEX.matcher(msg);
        if (mHora.find()) extraidos.put("horaAgendada",mHora.group(0));
        if (low.contains("amanhã") || low.contains("amanha")) {
            extraidos.put("dataAgendada",LocalDate.now().plusDays(1).toString());
        } else if (low.contains("hoje")) {
            extraidos.put("dataAgendada",LocalDate.now().toString());
        }
        if (low.contains("particular")) { extraidos.put("modalidade","PARTICULAR"); extraidos.put("convenioNome","Particular"); }
        else if (low.contains("sus")) { extraidos.put("modalidade","SUS"); extraidos.put("convenioNome","SUS"); }
        if (low.contains("aceito") || low.contains("concordo") || low.contains("pode confirmar") || low.contains("confirmar agendamento")) {
            extraidos.put("aceiteLgpd",true);
        }

        if (extracaoRecente!=null && "ILEGIVEL".equals(extracaoRecente.legibilidade())) {
            String mot=extracaoRecente.motivoIlegibilidade().isBlank() ? "a foto ficou pouco nítida" : extracaoRecente.motivoIlegibilidade();
            return new DecisaoTurno(
                "Recebi sua foto, mas "+mot+". Poderia tirar outra foto mais nítida e bem iluminada da requisição para eu conferir direitinho?",
                "MARCACAO_EXAME",false,"",false,extraidos,"LOCAL_FALLBACK");
        }

        for (String bloq : Arrays.stream(cfg.conveniosBloqueados().split("[,;\\n]")).map(String::trim).filter(s->!s.isEmpty()).toList()) {
            if (low.contains(bloq.toLowerCase(Locale.ROOT))) {
                String txt=cfg.mensagemBloqueioConvenio().isBlank()
                    ? "No momento não atendemos "+bloq+". Se quiser, posso calcular seu orçamento particular agora!"
                    : cfg.mensagemBloqueioConvenio();
                return new DecisaoTurno(txt,"DUVIDA_GERAL",false,"",false,Map.of(),"LOCAL_FALLBACK");
            }
        }
        if (low.contains("atendente") || low.contains("humano") || low.contains("falar com alguem") || low.contains("falar com alguém")) {
            return new DecisaoTurno(
                "Vou transferir você agora para nossa equipe da recepção. Em instantes alguém continua seu atendimento por aqui!",
                "HANDOFF_HUMANO",true,"Paciente solicitou atendimento humano",false,extraidos,"LOCAL_FALLBACK");
        }
        if (low.contains("resultado") || low.contains("laudo") || low.contains("pronto")) {
            String url=cfg.portalResultadosUrl().isBlank() ? "o portal de resultados do laboratório" : cfg.portalResultadosUrl();
            if (low.contains("perdi") || low.contains("senha") || low.contains("não consigo") || low.contains("nao consigo")) {
                return new DecisaoTurno(
                    "Entendi! Como você precisa de ajuda com o acesso ao protocolo, vou encaminhar para nossa recepção verificar para você.",
                    "RESULTADO_LAUDO",true,"Dúvida ou perda de acesso a laudo",false,extraidos,"LOCAL_FALLBACK");
            }
            return new DecisaoTurno(
                "Você pode consultar seus resultados online em "+url+" usando o login e a senha do comprovante de atendimento. Se tiver qualquer dificuldade com o acesso, me avise que chamo a recepção!",
                "RESULTADO_LAUDO",false,"",false,extraidos,"LOCAL_FALLBACK");
        }

        var examesAchados=new ArrayList<Recepcao.PrecoExame>();
        for (var p : precos) {
            if (!p.ativo()) continue;
            if (low.contains(p.nome().toLowerCase(Locale.ROOT)) || (!p.codigo().isEmpty() && low.contains(p.codigo().toLowerCase(Locale.ROOT)))) {
                examesAchados.add(p);
            } else {
                for (String sin : p.sinonimos().split("[,;\\n]")) {
                    String s=sin.trim().toLowerCase(Locale.ROOT);
                    if (s.length()>=3 && low.contains(s)) { examesAchados.add(p); break; }
                }
            }
        }
        if (!examesAchados.isEmpty()) {
            extraidos.put("exames",examesAchados.stream().map(a->Map.of("nome",a.nome(),"codigo",a.codigo())).toList());
        }

        var combinado=new LinkedHashMap<String,Object>(rascunhoAtual);
        combinado.putAll(extraidos);
        boolean podeFinalizar=Boolean.TRUE.equals(combinado.get("aceiteLgpd"))
            && combinado.get("modalidade")!=null && combinado.get("dataAgendada")!=null
            && combinado.get("horaAgendada")!=null && (low.contains("confirm") || low.contains("agendar") || low.contains("marcar"));
        if (podeFinalizar) {
            return new DecisaoTurno(
                "Perfeito! Registrei sua pré-marcação para "+combinado.get("dataAgendada")+" às "+combinado.get("horaAgendada")
                    +". Nossa recepção vai conferir seus dados e documentos no CompuLab e enviar a confirmação final por aqui!",
                "MARCACAO_EXAME",false,"",true,extraidos,"LOCAL_FALLBACK");
        }

        if (low.contains("preço") || low.contains("preco") || low.contains("valor") || low.contains("quanto") || low.contains("orçamento") || low.contains("orcamento")) {
            if (!examesAchados.isEmpty()) {
                long total=examesAchados.stream().mapToLong(Recepcao.PrecoExame::precoCentavos).sum();
                var sb=new StringBuilder("Estimativa particular pela nossa tabela:\n");
                for (var a : examesAchados) {
                    sb.append("• ").append(a.nome()).append(": R$ ")
                      .append(String.format(Locale.forLanguageTag("pt-BR"),"%.2f",a.precoCentavos()/100.0));
                    if (a.jejumHoras()!=null && a.jejumHoras()>0) sb.append(" (Jejum de ").append(a.jejumHoras()).append("h)");
                    sb.append("\n");
                }
                sb.append("Total estimado: R$ ").append(String.format(Locale.forLanguageTag("pt-BR"),"%.2f",total/100.0))
                  .append(" (sujeito à conferência da requisição pela recepção). Deseja agendar um horário na manhã?");
                return new DecisaoTurno(sb.toString(),"ORCAMENTO",false,"",false,extraidos,"LOCAL_FALLBACK");
            }
            return new DecisaoTurno(
                "Para passar seu orçamento certinho sem erro, pode enviar a foto da requisição médica ou o nome completo dos exames? Se algum exame não constar na tabela rápida, encaminho na hora para nossa recepção confirmar!",
                "ORCAMENTO",false,"",false,extraidos,"LOCAL_FALLBACK");
        }
        if (low.contains("sus")) {
            return new DecisaoTurno(
                "Atendemos SUS sim! Para adiantar sua marcação na grade da manhã ("+cfg.agendaInicio().format(HORA_FMT)+" às "+cfg.agendaFim().format(HORA_FMT)+"), por favor envie uma foto nítida da requisição médica e do seu Cartão SUS (CNS), além do seu CPF e CEP.",
                "MARCACAO_EXAME",false,"",false,extraidos,"LOCAL_FALLBACK");
        }
        String boas=cfg.mensagemBoasVindas().isBlank()
            ? "Olá! Sou a assistente virtual da recepção. Para marcar seus exames na grade da manhã, me diga se será Particular, Convênio ou SUS e envie a foto da sua requisição médica."
            : cfg.mensagemBoasVindas();
        return new DecisaoTurno(boas,"MARCACAO_EXAME",false,"",false,extraidos,"LOCAL_FALLBACK");
    }
}
