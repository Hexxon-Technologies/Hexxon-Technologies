package br.com.hexxon.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class WhatsAppCliente {
    private static final int MAX_MIDIA_BYTES=10*1024*1024;

    private final ObjectMapper json;
    private final HttpClient http;
    private final String accessToken;
    private final String appSecret;
    private final String verifyToken;
    private final String baseUrl;

    WhatsAppCliente(ObjectMapper json,
                    @Value("${HX_WHATSAPP_TOKEN:}") String accessToken,
                    @Value("${HX_WHATSAPP_APP_SECRET:}") String appSecret,
                    @Value("${HX_WHATSAPP_VERIFY_TOKEN:}") String verifyToken,
                    @Value("${hexxon.whatsapp.base-url:https://graph.facebook.com/v21.0}") String baseUrl) {
        this.json=json;
        this.accessToken=accessToken==null ? "" : accessToken.trim();
        this.appSecret=appSecret==null ? "" : appSecret.trim();
        this.verifyToken=verifyToken==null ? "" : verifyToken.trim();
        this.baseUrl=baseUrl.replaceAll("/+$","");
        this.http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    }

    boolean tokenConfigurado() { return !accessToken.isBlank(); }
    boolean appSecretConfigurado() { return !appSecret.isBlank(); }
    boolean verifyTokenConfigurado() { return !verifyToken.isBlank(); }

    boolean verificarToken(String recebido) {
        if (verifyToken.isBlank() || recebido==null) return false;
        return MessageDigest.isEqual(
            verifyToken.getBytes(StandardCharsets.UTF_8),
            recebido.getBytes(StandardCharsets.UTF_8));
    }

    boolean verificarAssinatura(String headerSig,byte[] corpoBruto) {
        if (appSecret.isBlank() || headerSig==null || !headerSig.startsWith("sha256=") || corpoBruto==null)
            return false;
        try {
            var mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(appSecret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            String esperado="sha256="+HexFormat.of().formatHex(mac.doFinal(corpoBruto));
            return MessageDigest.isEqual(
                esperado.getBytes(StandardCharsets.US_ASCII),
                headerSig.trim().getBytes(StandardCharsets.US_ASCII));
        } catch (Exception e) {
            return false;
        }
    }

    boolean enviarTexto(String phoneNumberId,String destinatario,String mensagem) {
        if (!tokenConfigurado() || phoneNumberId==null || phoneNumberId.isBlank()
                || destinatario==null || destinatario.isBlank() || mensagem==null || mensagem.isBlank()) {
            return false;
        }
        String para=destinatario.replaceAll("\\D","");
        if (para.length()<10) return false;
        try {
            String body=json.writeValueAsString(Map.of(
                "messaging_product","whatsapp",
                "recipient_type","individual",
                "to",para,
                "type","text",
                "text",Map.of("preview_url",false,"body",mensagem)
            ));
            var req=HttpRequest.newBuilder(URI.create(baseUrl+"/"+phoneNumberId+"/messages"))
                .timeout(Duration.ofSeconds(12))
                .header("Authorization","Bearer "+accessToken)
                .header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body,StandardCharsets.UTF_8))
                .build();
            var resp=http.send(req,HttpResponse.BodyHandlers.discarding());
            return resp.statusCode()>=200 && resp.statusCode()<300;
        } catch (Exception e) {
            return false;
        }
    }

    boolean enviarTemplate(String phoneNumberId,String destinatario,String templateNome,
                           String idioma,List<String> parametros) {
        if (!tokenConfigurado() || phoneNumberId==null || phoneNumberId.isBlank()
                || destinatario==null || destinatario.isBlank()
                || templateNome==null || templateNome.isBlank()) {
            return false;
        }
        String para=destinatario.replaceAll("\\D","");
        if (para.length()<10) return false;
        String lang=(idioma==null || idioma.isBlank()) ? "pt_BR" : idioma.trim();
        try {
            var tpl=new java.util.LinkedHashMap<String,Object>();
            tpl.put("name",templateNome.trim());
            tpl.put("language",Map.of("code",lang));
            if (parametros!=null && !parametros.isEmpty()) {
                var params=parametros.stream().map(v->Map.<String,Object>of("type","text","text",v==null?"":v)).toList();
                tpl.put("components",List.of(Map.of("type","body","parameters",params)));
            }
            String body=json.writeValueAsString(Map.of(
                "messaging_product","whatsapp",
                "to",para,
                "type","template",
                "template",tpl
            ));
            var req=HttpRequest.newBuilder(URI.create(baseUrl+"/"+phoneNumberId+"/messages"))
                .timeout(Duration.ofSeconds(12))
                .header("Authorization","Bearer "+accessToken)
                .header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body,StandardCharsets.UTF_8))
                .build();
            var resp=http.send(req,HttpResponse.BodyHandlers.discarding());
            return resp.statusCode()>=200 && resp.statusCode()<300;
        } catch (Exception e) {
            return false;
        }
    }

    record MidiaBaixada(String mimeType,byte[] dados) {}

    MidiaBaixada baixarMidia(String mediaId) {
        if (!tokenConfigurado() || mediaId==null || !mediaId.matches("[A-Za-z0-9_.-]{3,128}")) return null;
        try {
            var metaReq=HttpRequest.newBuilder(URI.create(baseUrl+"/"+mediaId))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization","Bearer "+accessToken)
                .GET().build();
            var metaResp=http.send(metaReq,HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (metaResp.statusCode()<200 || metaResp.statusCode()>=300) return null;
            JsonNode meta=json.readTree(metaResp.body());
            String url=meta.path("url").asText("").trim();
            String mime=meta.path("mime_type").asText("").trim();
            if (url.isEmpty() || !(url.startsWith("https://") || url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost")))
                return null;
            var binReq=HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization","Bearer "+accessToken)
                .GET().build();
            var binResp=http.send(binReq,HttpResponse.BodyHandlers.ofByteArray());
            if (binResp.statusCode()<200 || binResp.statusCode()>=300) return null;
            byte[] bytes=binResp.body();
            if (bytes==null || bytes.length==0 || bytes.length>MAX_MIDIA_BYTES) return null;
            if (mime.isEmpty()) mime=binResp.headers().firstValue("Content-Type").orElse("application/octet-stream");
            int semi=mime.indexOf(';');
            if (semi>0) mime=mime.substring(0,semi).trim();
            return new MidiaBaixada(mime,bytes);
        } catch (Exception e) {
            return null;
        }
    }
}
