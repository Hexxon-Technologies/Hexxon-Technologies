package br.com.hexxon.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/webhooks/whatsapp")
class WhatsAppWebhook {
    private final WhatsAppCliente cliente;
    private final Recepcao recepcao;
    private final ObjectMapper json;

    WhatsAppWebhook(WhatsAppCliente cliente,Recepcao recepcao,ObjectMapper json) {
        this.cliente=cliente;
        this.recepcao=recepcao;
        this.json=json;
    }

    @GetMapping(produces=MediaType.TEXT_PLAIN_VALUE)
    ResponseEntity<String> verificar(@RequestParam(name="hub.mode",required=false) String mode,
                                     @RequestParam(name="hub.verify_token",required=false) String token,
                                     @RequestParam(name="hub.challenge",required=false) String challenge) {
        if ("subscribe".equals(mode) && cliente.verificarToken(token) && challenge!=null && challenge.length()<=128) {
            return ResponseEntity.ok(challenge);
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Verificação rejeitada.");
    }

    @PostMapping(consumes=MediaType.APPLICATION_JSON_VALUE,produces=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String,Object>> receber(@RequestHeader(name="X-Hub-Signature-256",required=false) String assinatura,
                                               @RequestBody byte[] corpoBruto) {
        if (!cliente.verificarAssinatura(assinatura,corpoBruto)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("erro","Assinatura inválida."));
        }
        int processados=0;
        try {
            JsonNode root=json.readTree(new String(corpoBruto,StandardCharsets.UTF_8));
            for (JsonNode entry : root.path("entry")) {
                for (JsonNode change : entry.path("changes")) {
                    String field=change.path("field").asText("");
                    JsonNode value=change.path("value");
                    String phoneNumberId=value.path("metadata").path("phone_number_id").asText("").trim();
                    if (phoneNumberId.isEmpty()) continue;

                    if ("smb_message_echoes".equals(field)) {
                        for (JsonNode eco : value.path("message_echoes")) {
                            String wamid=eco.path("id").asText("").trim();
                            String para=eco.path("to").asText("").trim();
                            String texto=extrairTexto(eco);
                            if (!para.isEmpty() && recepcao.processarEcoCelularWebhook(phoneNumberId,para,wamid,texto)) {
                                processados++;
                            }
                        }
                        continue;
                    }

                    if (!"messages".equals(field)) continue;
                    var nomes=new HashMap<String,String>();
                    for (JsonNode ct : value.path("contacts")) {
                        String waId=ct.path("wa_id").asText("").trim();
                        String nome=ct.path("profile").path("name").asText("").trim();
                        if (!waId.isEmpty() && !nome.isEmpty()) nomes.put(waId,nome);
                    }
                    for (JsonNode msg : value.path("messages")) {
                        String wamid=msg.path("id").asText("").trim();
                        String de=msg.path("from").asText("").trim();
                        String tipo=msg.path("type").asText("text").toLowerCase();
                        if (de.isEmpty()) continue;
                        String nome=nomes.getOrDefault(de,"");
                        String texto=extrairTexto(msg);
                        String mediaId=null;
                        if ("image".equals(tipo)) mediaId=msg.path("image").path("id").asText("").trim();
                        else if ("audio".equals(tipo)) mediaId=msg.path("audio").path("id").asText("").trim();
                        if (recepcao.processarMensagemWebhook(phoneNumberId,de,nome,wamid,tipo,texto,mediaId)) {
                            processados++;
                        }
                    }
                }
            }
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("erro","Payload de webhook inválido."));
        }
        return ResponseEntity.ok(Map.of("status","ok","processados",processados));
    }

    private static String extrairTexto(JsonNode msg) {
        String tipo=msg.path("type").asText("text").toLowerCase();
        return switch (tipo) {
            case "text" -> msg.path("text").path("body").asText("").trim();
            case "image" -> msg.path("image").path("caption").asText("").trim();
            case "button" -> msg.path("button").path("text").asText("").trim();
            case "interactive" -> {
                String reply=msg.path("interactive").path("button_reply").path("title").asText("").trim();
                yield reply.isEmpty() ? msg.path("interactive").path("list_reply").path("title").asText("").trim() : reply;
            }
            default -> "";
        };
    }
}
