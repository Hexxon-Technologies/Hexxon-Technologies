package br.com.hexxon.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RecepcaoIATest {
    private static final ObjectMapper JSON=new ObjectMapper();

    private static Recepcao.Config configTeste() {
        return new Recepcao.Config(true,"COEXISTENCE",LocalTime.of(7,0),LocalTime.of(17,0),
            "1,2,3,4,5,6",LocalTime.of(7,0),LocalTime.of(11,30),15,3,true,
            "https://bioresultados.com.br","Particular, SUS, IPE","Unimed",
            "Não atendemos Unimed, mas fazemos orçamento particular!","Olá!",12,
            "1234567890","","",true,"gpt-4.1-mini","gpt-4.1","gpt-4o-mini-transcribe",1);
    }

    @Test
    void validaAssinaturaETokenMetaEmTempoConstante() throws Exception {
        var cli=new WhatsAppCliente(JSON,"tok-teste","segredo-app-meta","token-verif-123","http://127.0.0.1:9");
        assertTrue(cli.tokenConfigurado());
        assertTrue(cli.appSecretConfigurado());
        assertTrue(cli.verifyTokenConfigurado());
        assertTrue(cli.verificarToken("token-verif-123"));
        assertFalse(cli.verificarToken("token-errado"));

        byte[] corpo="{\"object\":\"whatsapp_business_account\"}".getBytes(StandardCharsets.UTF_8);
        var mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("segredo-app-meta".getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        String sig="sha256="+HexFormat.of().formatHex(mac.doFinal(corpo));
        assertTrue(cli.verificarAssinatura(sig,corpo));
        assertFalse(cli.verificarAssinatura(sig,"{\"adulterado\":true}".getBytes(StandardCharsets.UTF_8)));
        assertFalse(cli.verificarAssinatura("sha256=deadbeef",corpo));
        assertFalse(cli.verificarAssinatura(null,corpo));

        var semSegredo=new WhatsAppCliente(JSON,"","","","http://127.0.0.1:9");
        assertFalse(semSegredo.verificarAssinatura(sig,corpo));
        assertFalse(semSegredo.verificarToken("token-verif-123"));
    }

    @Test
    void estimaMicroUsdPorModeloEAudio() {
        assertEquals(2000L,RecepcaoIA.estimarMicroUsd("gpt-4.1-mini",1000,1000,0));
        assertEquals(10000L,RecepcaoIA.estimarMicroUsd("gpt-4.1",1000,1000,0));
        assertEquals(1500L,RecepcaoIA.estimarMicroUsd("gpt-4o-mini-transcribe",0,0,30));
    }

    @Test
    void integraOpenAiChatVisaoAudioECepComServidorLocal() throws Exception {
        HttpServer srv=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        srv.createContext("/v1/chat/completions",ex->{
            String reqBody=new String(ex.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
            String inner=reqBody.contains("image_url")
                ? "{\"categoria\":\"REQUISICAO\",\"legibilidade\":\"LEGIVEL\",\"motivoIlegibilidade\":\"\",\"campos\":{\"pacienteNome\":\"Maria Ficticia\",\"medicoCrm\":\"CRM/RS 12345\"},\"exames\":[{\"nome\":\"Glicose\",\"codigo\":\"GLIC\",\"confiancaIa\":\"ALTA\"}]}"
                : "{\"resposta\":\"Perfeito, Maria! Horário 08:30 reservado.\",\"intencao\":\"MARCACAO_EXAME\",\"transferirHumano\":false,\"motivoTransferencia\":\"\",\"finalizarMarcacao\":true,\"dadosExtraidos\":{\"modalidade\":\"PARTICULAR\",\"pacienteNome\":\"Maria Ficticia\",\"dataAgendada\":\"2026-12-22\",\"horaAgendada\":\"08:30\",\"aceiteLgpd\":true}}";
            byte[] resp=JSON.writeValueAsBytes(Map.of(
                "choices",List.of(Map.of("message",Map.of("content",inner))),
                "usage",Map.of("prompt_tokens",250,"completion_tokens",80)
            ));
            ex.getResponseHeaders().add("Content-Type","application/json");
            ex.sendResponseHeaders(200,resp.length);
            ex.getResponseBody().write(resp);
            ex.close();
        });
        srv.createContext("/v1/audio/transcriptions",ex->{
            byte[] resp="{\"text\":\"Quero marcar glicose amanha as oito e meia\"}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type","application/json");
            ex.sendResponseHeaders(200,resp.length);
            ex.getResponseBody().write(resp);
            ex.close();
        });
        srv.createContext("/ws/96015000/json/",ex->{
            byte[] resp="{\"logradouro\":\"Rua Quinze de Novembro\",\"bairro\":\"Centro\",\"localidade\":\"Pelotas\",\"uf\":\"RS\",\"ibge\":\"4314407\"}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type","application/json");
            ex.sendResponseHeaders(200,resp.length);
            ex.getResponseBody().write(resp);
            ex.close();
        });
        srv.start();
        try {
            String base="http://127.0.0.1:"+srv.getAddress().getPort();
            var gateway=org.mockito.Mockito.mock(IntelligenceGateway.class,call->{
                String method=call.getMethod().getName();
                if("habilitada".equals(method))return true;
                boolean audio="audio".equals(method);
                byte[] payload=audio?(byte[])call.getArgument(3):JSON.writeValueAsBytes((Object)call.getArgument(3));
                var req=java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+"/v1/"+(audio?"audio/transcriptions":"chat/completions")))
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(payload)).build();
                return JSON.readTree(java.net.http.HttpClient.newHttpClient().send(req,java.net.http.HttpResponse.BodyHandlers.ofString()).body());
            });
            var ia=new RecepcaoIA(JSON,null,gateway,base+"/ws");
            assertTrue(ia.configurada(null));

            var cep=ia.consultarCep("96015-000");
            assertNotNull(cep);
            assertEquals("Pelotas",cep.cidade());
            assertEquals("4314407",cep.codIbge());

            var visao=ia.analisarImagem(null,null,configTeste(),new byte[]{1,2,3,4},"image/png");
            assertEquals("OPENAI_VISION",visao.motor());
            assertEquals("REQUISICAO",visao.categoria());
            assertEquals("LEGIVEL",visao.legibilidade());
            assertEquals(1,visao.exames().size());

            String transc=ia.transcreverAudio(null,null,configTeste(),new byte[]{1,2,3,4,5},"voz.ogg","audio/ogg");
            assertTrue(transc.contains("glicose"));

            var turno=ia.conduzirTurno(null,null,configTeste(),List.of(),
                Map.of(LocalDate.of(2026,12,22),List.of(new Recepcao.HorarioSlot("08:30",3,0,3))),
                Map.of(),1,List.of(),"Confirmo particular 08:30",visao);
            assertEquals("OPENAI_CHAT",turno.motor());
            assertTrue(turno.finalizarMarcacao());
            assertEquals("PARTICULAR",turno.dadosExtraidos().get("modalidade"));
        } finally {
            srv.stop(0);
        }
    }

    @Test
    void enviaTemplateMetaForaDaJanela24h() throws Exception {
        var recebido=new java.util.concurrent.atomic.AtomicReference<String>("");
        var srv=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        srv.createContext("/v21.0/1234567890/messages",ex->{
            recebido.set(new String(ex.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
            byte[] out="{\"messages\":[{\"id\":\"wamid.tpl1\"}]}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type","application/json");
            ex.sendResponseHeaders(200,out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        srv.start();
        try {
            String base="http://127.0.0.1:"+srv.getAddress().getPort()+"/v21.0";
            var wa=new WhatsAppCliente(JSON,"tok-meta","sec-meta","ver-meta",base);
            assertTrue(wa.enviarTemplate("1234567890","+55 (53) 99999-1111","confirmacao_coleta","pt_BR",
                List.of("Maria","22/12 às 08:30")));
            assertTrue(recebido.get().contains("\"type\":\"template\""));
            assertTrue(recebido.get().contains("confirmacao_coleta"));
            assertTrue(recebido.get().contains("5553999991111"));
        } finally {
            srv.stop(0);
        }
    }
}
