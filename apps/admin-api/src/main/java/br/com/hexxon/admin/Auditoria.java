package br.com.hexxon.admin;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import static org.springframework.http.HttpStatus.*;

@RestController
@Transactional(readOnly=true)
class Auditoria {
    private final PortalCliente portal;
    private final RotinasLabs rotinas;
    private final JdbcClient db;

    Auditoria(PortalCliente portal,RotinasLabs rotinas,JdbcClient db) {
        this.portal=portal;
        this.rotinas=rotinas;
        this.db=db;
    }

    record Evento(OffsetDateTime instante,String autor,String fonte,String acao,String objeto,
                  Long revisao,UUID unidadeId,String unidade) {}
    record Pagina(List<RotinasLabs.Unidade> unidades,boolean organizacao,List<Evento> eventos,boolean mais) {}
    record Filtro(UUID unidade,String fonte,String busca,LocalDate inicio,LocalDate fim,Integer pagina) {}

    @GetMapping("/api/empresas/{id}/auditoria")
    public Pagina admin(@PathVariable UUID id,@ModelAttribute Filtro filtro) {
        if (!db.sql("SELECT EXISTS(SELECT FROM admin.organizacao WHERE id=?)").param(id).query(Boolean.class).single())
            throw new Falha(NOT_FOUND,"Organização não encontrada.");
        var unidades=db.sql("SELECT id,nome FROM admin.unidade WHERE organizacao_id=? ORDER BY principal DESC,nome")
            .param(id).query(RotinasLabs.Unidade.class).list();
        return buscar(id,unidades,true,GestaoEmpresaService.MODULOS_LABS,filtro);
    }

    @GetMapping("/portal/api/contextos/{vinculo}/auditoria")
    public Pagina labs(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                       @ModelAttribute Filtro filtro) {
        var area=portal.area(conta,vinculo);
        var c=area.contexto();
        if (!"administrador".equals(c.papel()) || area.modulosLabs().isEmpty())
            throw new Falha(FORBIDDEN,"A auditoria exige acesso administrativo ao Labs.");
        return buscar(c.organizacaoId(),rotinas.unidades(c),c.unidadeId()==null,area.modulosLabs(),filtro);
    }

    private Pagina buscar(UUID org,List<RotinasLabs.Unidade> unidades,boolean global,
                          Collection<String> modulos,Filtro f) {
        if (f.unidade()!=null) rotinas.validarUnidade(unidades,f.unidade());
        int pagina=f.pagina()==null?0:f.pagina();
        Qualidade.exigir(pagina>=0 && pagina<=100000 && (f.inicio()==null || f.fim()==null ||
            !f.inicio().isAfter(f.fim())),"Confira o período e a página.");
        var permitidos=new ArrayList<>(modulos);
        permitidos.add("geral");
        if (global && f.unidade()==null) permitidos.add("organizacao");
        var ids=unidades.stream().map(RotinasLabs.Unidade::id).filter(id->f.unidade()==null || f.unidade().equals(id)).toList();
        var linhas=db.sql("""
            SELECT a.instante,a.autor,a.fonte,a.acao,a.objeto,a.revisao,a.unidade_id,u.nome unidade
            FROM labs.auditoria a LEFT JOIN admin.unidade u ON u.id=a.unidade_id AND u.organizacao_id=a.organizacao_id
            WHERE a.organizacao_id=:org AND a.modulo IN (:modulos)
              AND (a.unidade_id IS NULL OR a.unidade_id IN (:ids))
              AND (:fonte='' OR a.fonte=:fonte)
              AND (:busca='' OR strpos(lower(concat_ws(' ',a.acao,a.autor,a.objeto)),lower(:busca))>0)
              AND (CAST(:inicio AS date) IS NULL OR a.instante >= CAST(:inicio AS date)::timestamp AT TIME ZONE 'America/Sao_Paulo')
              AND (CAST(:fim AS date) IS NULL OR a.instante < (CAST(:fim AS date)+1)::timestamp AT TIME ZONE 'America/Sao_Paulo')
            ORDER BY a.instante DESC,a.fonte,a.objeto,a.revisao DESC LIMIT 26 OFFSET :pular
            """).param("org",org).param("modulos",permitidos).param("ids",ids.isEmpty()?Collections.singletonList(null):ids)
            .param("fonte",Qualidade.texto(f.fonte(),40,false)).param("busca",Qualidade.texto(f.busca(),100,false))
            .param("inicio",f.inicio()).param("fim",f.fim()).param("pular",pagina*25).query(Evento.class).list();
        return new Pagina(unidades,global,linhas.stream().limit(25).toList(),linhas.size()>25);
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> falha(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));
    }
}
