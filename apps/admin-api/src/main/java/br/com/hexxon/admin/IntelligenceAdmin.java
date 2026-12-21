package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/intelligence")
class IntelligenceAdmin {
    private final JdbcClient db;
    private final IntelligenceGateway gateway;
    private final PasswordEncoder encoder;
    IntelligenceAdmin(JdbcClient db,IntelligenceGateway gateway,PasswordEncoder encoder){
        this.db=db;this.gateway=gateway;this.encoder=encoder;
    }
    private void admin(Seguranca.Conta c){
        if(c==null||!"ADMIN".equals(c.perfil))throw new Falha(FORBIDDEN,"Acesso restrito à Hexxon.");
    }

    @GetMapping
    Map<String,Object> painel(@AuthenticationPrincipal Seguranca.Conta c) {
        admin(c);
        var lista=db.sql("""
            WITH mes AS (SELECT (now() AT TIME ZONE 'America/Sao_Paulo')::date AS hoje),
            uso AS (SELECT organizacao_id,sum(custo) AS gasto,sum(reserva) AS reserva,count(*) AS chamadas,
                sum(custo) FILTER(WHERE canal='RECEPCAO') AS externo
                FROM admin.intelligence_uso WHERE instante>=date_trunc('month',now(),'America/Sao_Paulo')
                GROUP BY organizacao_id)
            SELECT o.id,o.nome,a.situacao,a.mensalidade_centavos AS mensalidade,a.plano,
                coalesce(g.ativa,false) AS ativa,g.equipe,g.recepcao,g.limite,g.cambio,g.data_cambio,g.remetente,
                coalesce(g.revisao,0) AS revisao,coalesce(g.versao,0) AS versao,
                coalesce(u.gasto,0) AS gasto,coalesce(u.reserva,0) AS reserva,coalesce(u.externo,0) AS externo,
                coalesce(u.chamadas,0) AS chamadas,t.prazo,t.concluida_em,
                round(coalesce(u.gasto,0)*extract(day from date_trunc('month',hoje)+interval '1 month -1 day')
                    /extract(day from hoje)) AS previsao,
                EXISTS(SELECT 1 FROM admin.implantacao i WHERE i.assinatura_id=a.id AND i.produto='labs'
                    AND i.situacao='ativa' AND a.situacao='vigente' AND g.assinatura_id=a.id) AS vigente
            FROM admin.organizacao o CROSS JOIN mes
            LEFT JOIN admin.assinatura a ON a.organizacao_id=o.id AND a.situacao<>'encerrada'
            LEFT JOIN admin.intelligence g ON g.organizacao_id=o.id
            LEFT JOIN uso u ON u.organizacao_id=o.id
            LEFT JOIN admin.intelligence_revisao t ON t.organizacao_id=o.id AND t.competencia=date_trunc('month',hoje)
            WHERE a.id IS NOT NULL OR g.organizacao_id IS NOT NULL OR u.organizacao_id IS NOT NULL
            ORDER BY o.nome,o.id
            """).query().listOfRows();
        return Map.of("instituicoes",lista,"cofre",gateway.pronto());
    }

    @GetMapping("/{id}")
    Map<String,Object> uso(@AuthenticationPrincipal Seguranca.Conta c,@PathVariable UUID id){
        admin(c);
        return Map.of("operacoes",db.sql("""
            SELECT canal,operacao,modelo,estado,unidade_id,count(*) AS total,sum(entrada) AS entrada,
                sum(saida) AS saida,sum(custo) AS custo,sum(reserva) AS reserva,max(instante) AS ultima
            FROM admin.intelligence_uso WHERE organizacao_id=? AND instante>=date_trunc('month',now(),'America/Sao_Paulo')
            GROUP BY canal,operacao,modelo,estado,unidade_id ORDER BY ultima DESC
            """).param(id).query().listOfRows(),"eventos",db.sql("""
            SELECT instante,autor,acao FROM admin.evento WHERE organizacao_id=? AND acao LIKE 'Intelligence %'
            ORDER BY instante DESC LIMIT 15
            """).param(id).query().listOfRows());
    }

    record Config(long revisao,boolean ativa,boolean equipe,boolean recepcao,long limite,
                  BigDecimal cambio,String remetente,String chave,String senha) {
        public String toString(){return "Configuração protegida";}
    }

    @PutMapping("/{id}")
    @Transactional
    void configurar(@AuthenticationPrincipal Seguranca.Conta c,@PathVariable UUID id,@RequestBody Config p){
        admin(c);
        if(p.senha==null||p.senha.length()>512||!encoder.matches(p.senha,
            db.sql("SELECT senha_hash FROM admin.operador WHERE id=?").param(c.id).query(String.class).single()))
            throw new Falha(FORBIDDEN,"Confira sua senha de administrador.");
        String email=Objects.toString(p.remetente,"").strip();
        if(!email.isEmpty()&&!PlanosIntelligence.email(email))throw new Falha(BAD_REQUEST,"Confira o remetente.");
        if(p.limite<10000||p.limite>1000000000000L||p.ativa&&!p.equipe&&!p.recepcao||
            p.cambio!=null&&(p.cambio.signum()<=0||p.cambio.doubleValue()>10000||p.cambio.scale()>4))
            throw new Falha(BAD_REQUEST,"Confira os canais, o limite e o câmbio.");
        UUID contrato=db.sql("""
            SELECT a.id FROM admin.assinatura a JOIN admin.produto_contratado p ON p.assinatura_id=a.id
            WHERE a.organizacao_id=? AND p.produto='labs' AND a.situacao<>'encerrada'
            """).param(id).query(UUID.class).optional().orElseThrow(()->new Falha(CONFLICT,"Confira a contratação do Labs."));
        var old=db.sql("SELECT segredo,versao,revisao,assinatura_id FROM admin.intelligence WHERE organizacao_id=?")
            .param(id).query().listOfRows().stream().findFirst().orElse(Map.of());
        if((long)old.getOrDefault("revisao",0L)!=p.revisao)throw conflito();
        boolean nova=p.chave!=null&&!p.chave.isBlank();
        if(!nova&&!contrato.equals(old.get("assinatura_id")))throw new Falha(BAD_REQUEST,"Insira a chave desta contratação.");
        long v=(long)old.getOrDefault("versao",0L)+(nova?1:0);
        byte[] segredo=nova?gateway.validar(id,v,p.chave.strip()):(byte[])old.get("segredo");
        int n=db.sql("""
            INSERT INTO admin.intelligence AS g(organizacao_id,assinatura_id,ativa,equipe,recepcao,limite,
                cambio,data_cambio,remetente,segredo,versao,revisao)
            VALUES (?,?,?,?,?,?,?,CASE WHEN ?::numeric IS NULL THEN NULL ELSE current_date END,?,?,?,1)
            ON CONFLICT (organizacao_id) DO UPDATE SET assinatura_id=excluded.assinatura_id,ativa=excluded.ativa,
                equipe=excluded.equipe,recepcao=excluded.recepcao,limite=excluded.limite,cambio=excluded.cambio,
                data_cambio=CASE WHEN g.cambio=excluded.cambio THEN g.data_cambio ELSE excluded.data_cambio END,
                remetente=excluded.remetente,segredo=excluded.segredo,versao=excluded.versao,revisao=g.revisao+1
            WHERE g.revisao=?
            """).params(id,contrato,p.ativa,p.equipe,p.recepcao,p.limite,p.cambio,p.cambio,email,segredo,v,p.revisao).update();
        if(n!=1)throw conflito();
        evento(id,c,(p.ativa?"habilitada":"pausada")+" · chave v"+v+" · limite USD "+BigDecimal.valueOf(p.limite,6));
    }
    private Falha conflito(){return new Falha(CONFLICT,"A configuração mudou. Atualize o painel.");}
    private void evento(UUID id,Seguranca.Conta c,String acao){
        db.sql("INSERT INTO admin.evento(organizacao_id,autor,acao) VALUES (?,?,?)")
          .params(id,c.getUsername(),"Intelligence · "+acao).update();
    }
    @PostMapping("/{id}/revisao")
    @Transactional
    void revisar(@AuthenticationPrincipal Seguranca.Conta c,@PathVariable UUID id,@RequestParam boolean concluir){
        admin(c);
        int n=concluir?db.sql("""
            UPDATE admin.intelligence_revisao SET concluida_em=now() WHERE organizacao_id=?
            AND competencia=date_trunc('month',current_date) AND concluida_em IS NULL
            """).param(id).update():db.sql("""
            INSERT INTO admin.intelligence_revisao(organizacao_id,competencia,operador,prazo)
            SELECT organizacao_id,date_trunc('month',current_date),?,current_date+1
            FROM admin.intelligence WHERE organizacao_id=? ON CONFLICT DO NOTHING
            """).params(c.id,id).update();
        if(n==1)evento(id,c,concluir?"revisão de custo concluída":"revisão de custo agendada");
    }
    @ExceptionHandler(Falha.class)
    ResponseEntity<?> falha(Falha f){return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));}
}
