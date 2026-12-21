package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static org.springframework.http.HttpStatus.*;

@RestController
@EnableScheduling
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/assistente")
class PlanosIntelligence {
    private final PortalCliente portal;
    private final RotinasLabs rotinas;
    private final JdbcClient db;
    private final ObjectMapper json;
    private final String token,endpoint;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    PlanosIntelligence(PortalCliente portal,RotinasLabs rotinas,JdbcClient db,ObjectMapper json,
         @Value("${HX_RESEND_KEY:}") String token,@Value("${HX_IA_TEST_PORT:0}") int port,
         @Value("${hexxon.host:127.0.0.1}") String host) {
        this.portal=portal;this.rotinas=rotinas;this.db=db;this.json=json;this.token=token;
        endpoint=port>0&&host.equals("127.0.0.1")?"http://127.0.0.1:"+port+"/emails":"https://api.resend.com/emails";
    }

    static boolean email(String s){
        return s!=null&&s.length()<=254&&s.matches("[\\w.+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}");
    }
    private UUID acesso(PortalCliente.Conta conta,UUID vinculo,UUID unidade){
        var a=portal.area(conta,vinculo);
        if(!a.modulosLabs().contains("recepcao_resultados")||!"administrador".equals(a.contexto().papel()))
            throw new Falha(FORBIDDEN,"A gestão de contatos exige administração e acesso à Recepção.");
        rotinas.validarUnidade(rotinas.unidades(a.contexto()),unidade);
        return a.contexto().organizacaoId();
    }
    private static final String POLITICA="SELECT g.organizacao_id,g.remetente,g.revisao "+IntelligenceGateway.CONTRATO+"""
        AND g.equipe AND EXISTS(SELECT 1 FROM admin.modulo_organizacao m WHERE m.assinatura_id=a.id
          AND m.produto='labs' AND m.modulo='recepcao_resultados' AND m.habilitado)
        """;
    private static final String ELEGIVEL="""
        SELECT f.*,g.remetente,g.revisao politica,c.email
        FROM labs.intelligence_frequencia f JOIN labs.intelligence_contato c ON c.id=f.id
        JOIN ("""+POLITICA+"""
        ) g ON g.organizacao_id=f.organizacao_id
        WHERE NOT EXISTS(SELECT 1 FROM labs.recepcao_marcacao a WHERE a.organizacao_id=c.organizacao_id
              AND lower(btrim(a.email))=lower(c.email))
          AND NOT EXISTS(SELECT 1 FROM labs.recepcao_marcacao m
            WHERE m.organizacao_id=f.organizacao_id AND m.unidade_id=f.unidade_id
            AND upper(regexp_replace(m.medico_crm,'[^a-zA-Z0-9]','','g'))=c.crm
            AND m.status<>'CANCELADO' AND (m.data_requisicao>f.ultima OR m.data_requisicao IS NULL))
        """;
    @Scheduled(fixedDelay=900000,initialDelay=15000)
    void monitorar(){
        db.sql("""
            INSERT INTO labs.intelligence_plano(organizacao_id,unidade_id,contato,revisao_contato,ultima,anteriores)
            SELECT organizacao_id,unidade_id,id,revisao,ultima,anteriores FROM (
            """+ELEGIVEL+") f ON CONFLICT DO NOTHING").update();
        db.sql("""
            UPDATE labs.intelligence_plano p SET estado='ENCERRADO',atualizado_em=now()
            WHERE estado IN ('ACEITO','REVISAO') AND EXISTS(
                SELECT 1 FROM labs.recepcao_marcacao m JOIN labs.intelligence_contato c ON c.id=p.contato
                WHERE m.organizacao_id=p.organizacao_id AND m.unidade_id=p.unidade_id
                AND m.status='LANCADO_COMPULAB' AND m.data_requisicao>p.ultima
                AND upper(regexp_replace(m.medico_crm,'[^a-zA-Z0-9]','','g'))=c.crm)
            """).update();
        db.sql("""
            UPDATE labs.intelligence_plano SET estado='INCERTO',atualizado_em=now()
            WHERE estado='ENVIANDO' AND atualizado_em<now()-interval '5 minutes'
            """).update();
    }

    @GetMapping("/planos")
    Map<String,Object> planos(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                              @RequestParam UUID unidade){
        UUID org=acesso(conta,vinculo,unidade);
        var cfg=db.sql(POLITICA+" AND g.organizacao_id=?").param(org).query().listOfRows().stream().findFirst();
        if(cfg.isEmpty())return Map.of("ativa",false);
        String de=(String)cfg.get().get("remetente");
        return Map.of("ativa",true,"remetente",de,"envio",!token.isBlank()&&email(de),
            "contatos",db.sql("""
              SELECT id,nome,crm,email,permitido,revisao FROM labs.intelligence_contato
              WHERE organizacao_id=? AND unidade_id=? ORDER BY nome
              """).params(org,unidade).query().listOfRows(),
            "planos",db.sql("""
              SELECT p.id,p.ultima,p.anteriores,p.estado,p.acompanhar,c.nome,c.crm,c.email,c.revisao,
                  current_date-p.ultima AS dias,p.acompanhar<=current_date AS revisar
              FROM labs.intelligence_plano p JOIN labs.intelligence_contato c ON c.id=p.contato
              WHERE p.organizacao_id=? AND p.unidade_id=? AND (p.estado<>'REVISAO' OR EXISTS(
                SELECT 1 FROM (
              """+ELEGIVEL+"""
                ) f WHERE f.id=c.id AND f.ultima=p.ultima AND f.revisao=p.revisao_contato))
              ORDER BY p.estado='REVISAO' DESC,p.atualizado_em DESC LIMIT 100
              """).params(org,unidade).query().listOfRows());
    }

    record Contato(UUID unidade,String nome,String crm,String email,boolean permitido,long revisao){}
    @PostMapping("/contato")
    @Transactional
    void salvar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,@RequestBody Contato c){
        UUID org=acesso(conta,vinculo,c.unidade);
        String crm=Objects.toString(c.crm,"").toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]","");
        if(!crm.matches("([A-Z]{2}[0-9]{1,10}|[0-9]{1,10}[A-Z]{2})")||!email(c.email)
            ||c.nome==null||c.nome.isBlank()||c.nome.length()>120)
            throw new Falha(BAD_REQUEST,"Confira nome, CRM com UF e e-mail profissional.");
        if(c.permitido&&db.sql("""
            SELECT EXISTS(SELECT FROM labs.recepcao_marcacao WHERE organizacao_id=? AND lower(btrim(email))=lower(?))
            """).params(org,c.email).query(Boolean.class).single())
            throw new Falha(BAD_REQUEST,"Use um endereço profissional exclusivo e verificado.");
        int n=db.sql("""
            INSERT INTO labs.intelligence_contato AS c(organizacao_id,unidade_id,nome,crm,email,permitido,verificado_por)
            VALUES(?,?,?,?,?,?,?) ON CONFLICT(organizacao_id,unidade_id,crm) DO UPDATE
            SET revisao=c.revisao+1,nome=excluded.nome,email=excluded.email,permitido=excluded.permitido,
                verificado_por=excluded.verificado_por,verificado_em=now() WHERE c.revisao=?
            """).params(org,c.unidade,c.nome.strip(),crm,c.email,c.permitido,vinculo,c.revisao).update();
        if(n!=1)throw conflito();
        db.sql("""
            UPDATE labs.intelligence_plano p SET revisao_contato=c.revisao,atualizado_em=now()
            FROM labs.intelligence_contato c WHERE p.contato=c.id AND p.estado='REVISAO'
            AND c.organizacao_id=? AND c.unidade_id=? AND c.crm=?
            """).params(org,c.unidade,crm).update();
        monitorar();
    }

    record Acao(UUID unidade,UUID plano,String acao,String assunto,String corpo,String destinatario,
                String remetente,long revisao,boolean cobertura){}
    private Falha conflito(){return new Falha(CONFLICT,"A situação mudou. Confira o plano novamente.");}
    @PostMapping("/plano")
    @Transactional
    void acao(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,@RequestBody Acao a){
        UUID org=acesso(conta,vinculo,a.unidade);
        if("enviar".equals(a.acao)){
            if(!a.cobertura||a.assunto==null||!a.assunto.matches("[^\\p{Cntrl}]{1,140}")||a.assunto.isBlank()
               ||a.corpo==null||a.corpo.isBlank()||a.corpo.length()>1800)
                throw new Falha(BAD_REQUEST,"Confira a cobertura, o assunto e a mensagem.");
            if(token.isBlank()||!email(a.remetente))throw new Falha(CONFLICT,"Canal de e-mail indisponível.");
            int count=db.sql("""
                UPDATE labs.intelligence_plano p SET estado='FILA',autor=?,assunto=?,corpo=?,destinatario=f.email,
                    remetente=f.remetente,politica=f.politica,atualizado_em=now()
                FROM (
                """+ELEGIVEL+"""
                ) f WHERE p.id=? AND p.organizacao_id=? AND p.unidade_id=? AND p.estado='REVISAO'
                AND p.contato=f.id AND p.ultima=f.ultima AND f.email=? AND f.remetente=? AND f.revisao=?
                """).params(vinculo,a.assunto,a.corpo,a.plano,org,a.unidade,a.destinatario,a.remetente,a.revisao).update();
            if(count!=1)throw conflito();
        }else{
            boolean retorno="retorno".equals(a.acao);
            if(!retorno&&!"dispensar".equals(a.acao))throw conflito();
            if(db.sql("""
                UPDATE labs.intelligence_plano SET estado=?,autor=?,atualizado_em=now()
                WHERE id=? AND organizacao_id=? AND unidade_id=? AND estado=?
                """).params(retorno?"RETORNO":"DISPENSADO",vinculo,a.plano,org,a.unidade,retorno?"ACEITO":"REVISAO")
                .update()!=1)throw conflito();
        }
    }

    @Scheduled(fixedDelay=5000)
    void enviar(){
        var job=db.sql("""
            UPDATE labs.intelligence_plano SET estado='ENVIANDO',atualizado_em=now() WHERE id=(
              SELECT id FROM labs.intelligence_plano WHERE estado='FILA' ORDER BY atualizado_em
              FOR UPDATE SKIP LOCKED LIMIT 1)
            RETURNING id,assunto,corpo,destinatario,remetente
            """).query().listOfRows().stream().findFirst();
        if(job.isEmpty())return;
        var j=job.get();
        boolean ok=!token.isBlank()&&db.sql("""
            SELECT EXISTS(SELECT 1 FROM labs.intelligence_plano p JOIN admin.vinculo v ON v.id=p.autor
              JOIN admin.unidade u ON u.id=p.unidade_id JOIN (
            """+ELEGIVEL+"""
              ) f ON f.id=p.contato WHERE p.id=? AND v.ativo AND u.ativa AND v.organizacao_id=p.organizacao_id
              AND (v.unidade_id IS NULL OR v.unidade_id=p.unidade_id) AND v.papel='administrador'
              AND NOT EXISTS(SELECT 1 FROM admin.permissao_organizacao perm WHERE perm.organizacao_id=v.organizacao_id
                  AND perm.papel=v.papel AND perm.permissao='lancar_atendimento_recepcao' AND NOT perm.permitido)
              AND v.convite='aceito' AND p.revisao_contato=f.revisao AND p.politica=f.politica AND p.ultima=f.ultima
              AND p.destinatario=f.email AND p.remetente=f.remetente)
            """).param(j.get("id")).query(Boolean.class).single();
        String state="BLOQUEADO",ref=null;
        if(ok)try{
            var payload=Map.of("from",j.get("remetente"),"to",List.of(j.get("destinatario")),
                "subject",j.get("assunto"),"text",j.get("corpo"));
            var request=HttpRequest.newBuilder(URI.create(endpoint)).timeout(Duration.ofSeconds(12))
                .header("Authorization","Bearer "+token).header("Content-Type","application/json")
                .header("Idempotency-Key","hx-"+j.get("id")).POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(payload))).build();
            var res=http.send(request,HttpResponse.BodyHandlers.ofString());
            if(res.statusCode()/100==2){
                ref=json.readTree(res.body()).path("id").asText("");
                state=ref.isBlank()?"INCERTO":"ACEITO";
            }else state=res.statusCode()>=500?"INCERTO":"ERRO";
        }catch(Exception e){state="INCERTO";}
        db.sql("""
            UPDATE labs.intelligence_plano SET estado=?,protocolo=?,atualizado_em=now(),
                acompanhar=CASE WHEN ?='ACEITO' THEN current_date+7 END WHERE id=? AND estado='ENVIANDO'
            """).params(state,ref,state,j.get("id")).update();
    }
    @ExceptionHandler(Falha.class)
    ResponseEntity<?> falha(Falha f){return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));}
}
