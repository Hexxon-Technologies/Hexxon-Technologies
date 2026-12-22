package br.com.hexxon.admin;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import static br.com.hexxon.admin.Qualidade.*;
import br.com.hexxon.admin.GestaoEmpresaService.Falha;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/cq")
class MateriaisCQ {
    private final JdbcClient db;
    private final RotinasLabs rotinas;
    private final CatalogoCQ catalogo;
    MateriaisCQ(JdbcClient db,RotinasLabs rotinas,CatalogoCQ catalogo) {
        this.db=db; this.rotinas=rotinas; this.catalogo=catalogo;
    }
    record Material(UUID id,String nome,String lote,String fabricante,LocalDate validade,
                    UUID maquina,Integer canal,String equipamento,LocalDate inicio,LocalDate fim,UUID substituir) {}
    record Codigo(UUID exame,String nome,String medida,UUID maquina,String nomeExameMaquina,LocalDate inicio,int revisao) {}
    record Versao(UUID material,UUID exame,BigDecimal alvo,BigDecimal dp,LocalDate inicio,LocalDate fim,UUID anterior,String motivo) {}
    record Acao(UUID referencia,LocalDate data,UUID leitura,Integer revisao,String tipo,String descricao) {}

    private String maquina(UUID org,UUID unidade,UUID maquina) {
        var nomes=db.sql("""
            SELECT nome FROM labs.interfaceamento_maquina WHERE organizacao_id=? AND unidade_id=? AND id=? AND ativo FOR UPDATE
            """).params(org,unidade,maquina).query(String.class).list();
        exigir(nomes.size()==1,"Equipamento indisponível nesta unidade.");
        return nomes.getFirst();
    }

    @GetMapping("/materiais")
    public Map<String,Object> listar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
            @RequestParam UUID unidade,@RequestParam LocalDate inicio,@RequestParam LocalDate fim) {
        var org=rotinas.qualidade(conta,vinculo,unidade).organizacaoId();
        exigir(!fim.isBefore(inicio) && !fim.isAfter(inicio.plusYears(1)),"Escolha até um ano.");
        return Map.of("materiais",db.sql("""
            SELECT id,nome,lote,fabricante,validade,maquina,canal,equipamento,inicio,fim
            FROM labs.cq_material WHERE organizacao_id=? AND unidade_id=? ORDER BY inicio DESC,nome
            """).params(org,unidade).query().listOfRows(),
            "maquinas",db.sql("""
            SELECT id,nome FROM labs.interfaceamento_maquina WHERE organizacao_id=? AND unidade_id=? AND ativo ORDER BY nome
            """).params(org,unidade).query().listOfRows(),
            "codigos",db.sql("""
            SELECT c.exame,c.maquina,c.codigo,c.inicio,c.fim FROM labs.cq_codigo c JOIN labs.cq_exame e ON e.id=c.exame
            WHERE e.organizacao_id=? AND e.unidade_id=? ORDER BY c.inicio DESC
            """).params(org,unidade).query().listOfRows(),
            "acoes",db.sql("""
            SELECT a.referencia,a.data,a.leitura,a.revisao,a.tipo,a.descricao,a.instante,p.identidade autor
            FROM labs.cq_acao_dia a JOIN labs.cq_referencia r ON r.id=a.referencia
            JOIN admin.vinculo v ON v.id=a.autor JOIN admin.pessoa p ON p.id=v.pessoa_id
            WHERE r.organizacao_id=? AND r.unidade_id=? AND a.data BETWEEN ? AND ? ORDER BY a.instante
            """).params(org,unidade,inicio,fim).query().listOfRows());
    }

    @Transactional @PostMapping("/materiais")
    public Map<String,UUID> criar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
            @RequestParam UUID unidade,@RequestBody Material d) {
        var org=rotinas.qualidade(conta,vinculo,unidade,"registrar_cq").organizacaoId();
        exigir(dataValida(d.inicio()) && dataValida(d.validade()) && !d.validade().isBefore(d.inicio()),"Confira início e validade.");
        String equipamento=texto(d.equipamento(),100,false);
        if(d.maquina()!=null) {
            equipamento=maquina(org,unidade,d.maquina());
            exigir(d.canal()!=null && (d.canal()==1 || d.canal()==2),"Selecione PRO IN 1 ou 2.");
            var anteriores=db.sql("""
                SELECT id FROM labs.cq_material WHERE maquina=? AND canal=? AND (fim IS NULL OR fim>=?) FOR UPDATE
                """).params(d.maquina(),d.canal(),d.inicio()).query(UUID.class).list();
            if(!anteriores.isEmpty()) {
                exigir(anteriores.size()==1 && anteriores.getFirst().equals(d.substituir()),"Confirme a troca do material vigente.");
                int n=db.sql("""
                    UPDATE labs.cq_material SET fim=? WHERE id=? AND inicio<? AND fim IS NULL
                    AND NOT EXISTS (SELECT FROM labs.cq_referencia r WHERE r.material_id=? AND r.inicio>=?)
                    """).params(d.inicio().minusDays(1),d.substituir(),d.inicio(),d.substituir(),d.inicio()).update();
                exigir(n==1,"A troca deve ocorrer após o início das versões anteriores.");
                db.sql("""
                    UPDATE labs.cq_referencia SET fim=? WHERE material_id=? AND (fim IS NULL OR fim>=?)
                    """).params(d.inicio().minusDays(1),d.substituir(),d.inicio()).update();
            }
        } else exigir(d.canal()==null,"Selecione o equipamento.");
        var id=db.sql("""
            INSERT INTO labs.cq_material(organizacao_id,unidade_id,nome,fabricante,lote,validade,maquina,equipamento,canal,inicio,autor)
            VALUES(?,?,?,?,?,?,?,?,?,?,?) RETURNING id
            """).params(org,unidade,texto(d.nome(),60,true),texto(d.fabricante(),100,true),texto(d.lote(),100,true),
                d.validade(),d.maquina(),equipamento,d.canal(),d.inicio(),vinculo).query(UUID.class).single();
        return Map.of("id",id);
    }

    @Transactional @PostMapping("/exame-maquina")
    public Map<String,UUID> codigo(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
            @RequestParam UUID unidade,@RequestBody Codigo d) {
        var org=rotinas.qualidade(conta,vinculo,unidade,"registrar_cq").organizacaoId();
        if(d.maquina()!=null) maquina(org,unidade,d.maquina());
        var e=d.exame()==null?catalogo.criar(org,unidade,vinculo,new CatalogoCQ.Cadastro(d.nome(),d.medida()),false)
            :catalogo.bloquear(org,unidade,d.exame());
        CatalogoCQ.exigirAtivo(e);
        if(d.maquina()!=null) {
            exigir(dataValida(d.inicio()),"Informe a data inicial do código.");
            var codigo=texto(d.nomeExameMaquina(),40,true);
            exigir(d.exame()==null || e.revisao()==d.revisao(),"Atualize o catálogo.");
            db.sql("UPDATE labs.cq_codigo SET fim=? WHERE maquina=? AND exame=? AND fim IS NULL AND inicio<?")
                .params(d.inicio().minusDays(1),d.maquina(),e.id(),d.inicio()).update();
            var conflitos=db.sql("""
                SELECT e.nome FROM labs.cq_codigo c JOIN labs.cq_exame e ON e.id=c.exame
                WHERE c.maquina=? AND (c.exame=? OR upper(c.codigo)=upper(?)) AND (c.fim IS NULL OR c.fim>=?)
                """).params(d.maquina(),e.id(),codigo,d.inicio()).query(String.class).list();
            exigir(conflitos.isEmpty(),"Confira a vigência ou código já usado por "+String.join(", ",conflitos));
            db.sql("INSERT INTO labs.cq_codigo(exame,maquina,codigo,inicio,autor) VALUES(?,?,?,?,?)")
                .params(e.id(),d.maquina(),codigo,d.inicio(),vinculo).update();
            db.sql("UPDATE labs.cq_exame SET revisao=revisao+1,vinculo_id=?,atualizado_em=now() WHERE id=?").params(vinculo,e.id()).update();
        } else exigir(d.exame()==null && texto(d.nomeExameMaquina(),40,false).isEmpty(),"Escolha uma máquina para o código.");
        return Map.of("id",e.id());
    }

    @Transactional @PostMapping("/versoes")
    public Map<String,UUID> versao(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
            @RequestParam UUID unidade,@RequestBody Versao d) {
        var org=rotinas.qualidade(conta,vinculo,unidade,"registrar_cq").organizacaoId();
        exigir(numero(d.alvo()) && numero(d.dp()) && d.dp().signum()>0 && dataValida(d.inicio())
            && (d.fim()==null || dataValida(d.fim()) && !d.fim().isBefore(d.inicio())),"Confira média, DP e vigência.");
        var ids=db.sql("""
            SELECT id FROM labs.cq_material WHERE id=? AND organizacao_id=? AND unidade_id=? AND inicio<=?
            AND (fim IS NULL OR fim>=?) FOR UPDATE
            """).params(d.material(),org,unidade,d.inicio(),d.fim()).query(UUID.class).list();
        exigir(!ids.isEmpty(),"Confira a vigência do material.");
        var exame=catalogo.bloquear(org,unidade,d.exame());
        CatalogoCQ.exigirAtivo(exame);
        if(d.anterior()!=null) {
            exigir(db.sql("""
                UPDATE labs.cq_referencia SET fim=? WHERE id=? AND material_id=? AND exame_id=? AND inicio<? AND (fim IS NULL OR fim>=?)
                """).params(d.inicio().minusDays(1),d.anterior(),d.material(),d.exame(),d.inicio(),d.inicio()).update()==1,
                "A data deve ser posterior ao início da versão e pertencer à vigência.");
        }
        exigir(!db.sql("""
            SELECT EXISTS(SELECT FROM labs.cq_referencia WHERE material_id=? AND exame_id=?
                AND daterange(inicio,fim,'[]') && daterange(?::date,?::date,'[]'))
            """).params(d.material(),d.exame(),d.inicio(),d.fim()).query(Boolean.class).single(),"Há uma versão nesse período.");
        var id=db.sql("""
            INSERT INTO labs.cq_referencia(organizacao_id,unidade_id,area,nome,lote,nivel,equipamento,medida,modo,
                alvo,dp,fabricante,inicio,fim,vinculo_id,exame_id,material_id,anterior,motivo_versao)
            SELECT organizacao_id,unidade_id,'bioquimica',?,lote,nome,equipamento,?,'desvio',?,?,fabricante,?,?,?,?,id,?,?
            FROM labs.cq_material WHERE id=? RETURNING id
            """).params(exame.nome(),exame.medida(),d.alvo(),d.dp(),d.inicio(),d.fim(),vinculo,d.exame(),d.anterior(),
                texto(d.motivo(),240,d.anterior()!=null),d.material()).query(UUID.class).single();
        return Map.of("id",id);
    }

    @Transactional @PostMapping("/ausencias")
    public Map<String,Integer> ausencias(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
            @RequestParam UUID unidade,@RequestBody List<Acao> itens) {
        exigir(!itens.isEmpty() && itens.size()<=500,"Selecione os exames não realizados.");
        for(var a:itens) {
            exigir("Não realizado".equals(a.tipo()),"Ação incompatível.");
            evento(conta,vinculo,unidade,a);
        }
        return Map.of("total",itens.size());
    }

    @Transactional @PostMapping("/acoes-dia")
    public Map<String,Boolean> evento(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
            @RequestParam UUID unidade,@RequestBody Acao d) {
        var org=rotinas.qualidade(conta,vinculo,unidade,"registrar_cq").organizacaoId();
        boolean falta="Não realizado".equals(d.tipo());
        exigir(d.tipo()!=null && d.referencia()!=null,"Informe a referência e a ação.");
        var exames=db.sql("""
            SELECT exame_id FROM labs.cq_referencia WHERE id=? AND organizacao_id=? AND unidade_id=? AND area='bioquimica'
            """).params(d.referencia(),org,unidade).query(UUID.class).list();
        exigir(!exames.isEmpty(),"Referência indisponível.");
        catalogo.bloquear(org,unidade,exames.getFirst());
        exigir(dataValida(d.data()) && !d.data().isAfter(LocalDate.now()) && (falta?d.leitura()==null && d.revisao()==null:
            List.of("Investigação","Ação corretiva","Conclusão").contains(d.tipo()) && d.leitura()!=null && d.revisao()!=null),"Evento inválido.");
        int n=db.sql("""
            INSERT INTO labs.cq_acao_dia(referencia,data,leitura,revisao,tipo,descricao,autor)
            SELECT id,?,?,?,?,?,? FROM labs.cq_referencia r WHERE organizacao_id=? AND unidade_id=? AND id=? AND area='bioquimica'
            AND (CASE WHEN ? THEN inicio<=? AND (fim IS NULL OR fim>=?) AND NOT EXISTS(
                SELECT FROM labs.cq_leitura l WHERE l.referencia=r.id AND l.data=? AND NOT l.anulada AND NOT EXISTS(
                  SELECT FROM labs.cq_leitura x WHERE x.id=l.id AND x.revisao>l.revisao))
            ELSE EXISTS(SELECT FROM labs.cq_leitura l WHERE l.referencia=r.id AND l.id=? AND l.revisao=? AND l.data=?
              AND NOT l.anulada AND NOT EXISTS(SELECT FROM labs.cq_leitura x WHERE x.id=l.id AND x.revisao>l.revisao)) END)
            """).params(d.data(),d.leitura(),d.revisao(),d.tipo(),texto(d.descricao(),500,!falta),vinculo,org,unidade,d.referencia(),
                falta,d.data(),d.data(),d.data(),d.leitura(),d.revisao(),d.data()).update();
        exigir(n==1,"Confira o exame e a data da ocorrência.");
        return Map.of("ok",true);
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> falha(Falha f) {return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));}
}
