package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import static org.springframework.http.HttpStatus.*;

@Service
class Institucional {
    private static final Pattern EMAIL=Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");
    private static final TypeReference<List<Destinatario>> LISTA_DEST=new TypeReference<>() {};

    private final JdbcClient db;
    private final ObjectMapper json;

    Institucional(JdbcClient db,ObjectMapper json) {
        this.db=db;
        this.json=json;
    }

    record Destinatario(String nome,String email,String cargo,boolean ativo) {}

    record Dados(UUID organizacaoId,String razaoSocial,String cnpj,String cnes,
                 String responsavelTecnico,String registroConselho,String endereco,
                 String cidadeUf,String telefone,String email,String rodapeDocumentos,
                 List<Destinatario> destinatarios,int revisao,OffsetDateTime atualizadoEm,
                 String atualizadoPor,boolean podeEditar) {}

    record Atualizacao(Integer revisao,String razaoSocial,String cnpj,String cnes,
                       String responsavelTecnico,String registroConselho,String endereco,
                       String cidadeUf,String telefone,String email,String rodapeDocumentos,
                       List<Destinatario> destinatarios) {}

    private static String limpar(String s,int max) {
        if (s==null) return "";
        String limpo=s.strip().replaceAll("[\\r\\n\\t]+"," ");
        if (limpo.length()>max) throw new Falha(BAD_REQUEST,"Texto acima do limite permitido ("+max+" caracteres).");
        return limpo;
    }

    private List<Destinatario> lerDestinatarios(String raw) {
        if (raw==null || raw.isBlank()) return List.of();
        try {
            return json.readValue(raw,LISTA_DEST);
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<Destinatario> validarDestinatarios(List<Destinatario> entrada) {
        if (entrada==null || entrada.isEmpty()) return List.of();
        if (entrada.size()>30) throw new Falha(BAD_REQUEST,"Limite de 30 destinatários por organização.");
        var vistos=new HashSet<String>();
        var saida=new ArrayList<Destinatario>(entrada.size());
        for (var d : entrada) {
            if (d==null) continue;
            String email=limpar(d.email(),200).toLowerCase(Locale.ROOT);
            if (email.isBlank() || !EMAIL.matcher(email).matches())
                throw new Falha(BAD_REQUEST,"Informe um e-mail válido para cada destinatário.");
            if (!vistos.add(email))
                throw new Falha(BAD_REQUEST,"Destinatário duplicado: "+email);
            String nome=limpar(d.nome(),120);
            String cargo=limpar(d.cargo(),80);
            saida.add(new Destinatario(nome,email,cargo,d.ativo()));
        }
        return saida;
    }

    Dados carregar(UUID orgId,boolean podeEditar) {
        record Row(String razaoSocial,String cnpj,String cnes,String responsavelTecnico,
                   String registroConselho,String endereco,String cidadeUf,String telefone,
                   String email,String rodapeDocumentos,String destinatarios,int revisao,
                   OffsetDateTime atualizadoEm,String atualizadoPor) {}
        var row=db.sql("""
            SELECT razao_social,cnpj,cnes,responsavel_tecnico,registro_conselho,endereco,cidade_uf,
                   telefone,email,rodape_documentos,destinatarios::text AS destinatarios,revisao,
                   atualizado_em,atualizado_por
            FROM admin.configuracao_institucional
            WHERE organizacao_id=?
            """).param(orgId).query(Row.class).optional();
        if (row.isEmpty()) {
            return new Dados(orgId,"","","","","","","","","","",List.of(),0,null,"",podeEditar);
        }
        var r=row.get();
        return new Dados(orgId,r.razaoSocial(),r.cnpj(),r.cnes(),r.responsavelTecnico(),
            r.registroConselho(),r.endereco(),r.cidadeUf(),r.telefone(),r.email(),
            r.rodapeDocumentos(),lerDestinatarios(r.destinatarios()),r.revisao(),
            r.atualizadoEm(),r.atualizadoPor(),podeEditar);
    }

    /** Resumo compacto formatado para cabeçalhos e rodapés de PDFs multiempresa. */
    String linhaIdentificacao(UUID orgId) {
        var d=carregar(orgId,false);
        var partes=new ArrayList<String>();
        if (!d.razaoSocial().isBlank()) partes.add(d.razaoSocial());
        if (!d.cnpj().isBlank()) partes.add("CNPJ "+d.cnpj());
        if (!d.cnes().isBlank()) partes.add("CNES "+d.cnes());
        if (!d.responsavelTecnico().isBlank()) {
            partes.add("RT: "+d.responsavelTecnico()
                +(d.registroConselho().isBlank()?"":" ("+d.registroConselho()+")"));
        }
        return String.join("  ·  ",partes);
    }

    String linhaContato(UUID orgId) {
        var d=carregar(orgId,false);
        var partes=new ArrayList<String>();
        if (!d.endereco().isBlank()) partes.add(d.endereco());
        if (!d.cidadeUf().isBlank()) partes.add(d.cidadeUf());
        if (!d.telefone().isBlank()) partes.add(d.telefone());
        if (!d.email().isBlank()) partes.add(d.email());
        return String.join("  ·  ",partes);
    }

    String rodape(UUID orgId) {
        return carregar(orgId,false).rodapeDocumentos();
    }

    @Transactional
    Dados salvar(UUID orgId,Atualizacao req,String autor,boolean podeEditar) {
        if (req==null) throw new Falha(BAD_REQUEST,"Informe os dados institucionais.");
        boolean existeOrg=db.sql("SELECT EXISTS(SELECT FROM admin.organizacao WHERE id=?)")
            .param(orgId).query(Boolean.class).single();
        if (!existeOrg) throw new Falha(NOT_FOUND,"Organização não encontrada.");

        String razao=limpar(req.razaoSocial(),200);
        String cnpj=limpar(req.cnpj(),30);
        String cnes=limpar(req.cnes(),30);
        String rt=limpar(req.responsavelTecnico(),160);
        String reg=limpar(req.registroConselho(),60);
        String end=limpar(req.endereco(),300);
        String cid=limpar(req.cidadeUf(),120);
        String tel=limpar(req.telefone(),50);
        String email=limpar(req.email(),200).toLowerCase(Locale.ROOT);
        if (!email.isBlank() && !EMAIL.matcher(email).matches())
            throw new Falha(BAD_REQUEST,"E-mail institucional inválido.");
        String rodape=limpar(req.rodapeDocumentos(),300);
        var dests=validarDestinatarios(req.destinatarios());
        String destJson;
        try {
            destJson=json.writeValueAsString(dests);
        } catch (Exception e) { throw new IllegalStateException(e); }

        var atual=db.sql("SELECT revisao FROM admin.configuracao_institucional WHERE organizacao_id=? FOR UPDATE")
            .param(orgId).query(Integer.class).optional();
        int revEsperada=req.revisao()==null?0:req.revisao();
        if (atual.isEmpty()) {
            if (revEsperada!=0)
                throw new Falha(CONFLICT,"Configuração institucional alterada. Atualize a página.");
            db.sql("""
                INSERT INTO admin.configuracao_institucional(organizacao_id,razao_social,cnpj,cnes,
                    responsavel_tecnico,registro_conselho,endereco,cidade_uf,telefone,email,
                    rodape_documentos,destinatarios,revisao,atualizado_em,atualizado_por)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?::jsonb,1,now(),?)
                """).params(orgId,razao,cnpj,cnes,rt,reg,end,cid,tel,email,rodape,destJson,autor).update();
        } else {
            if (atual.get()!=revEsperada)
                throw new Falha(CONFLICT,"Configuração institucional alterada em outra sessão. Atualize para continuar.");
            db.sql("""
                UPDATE admin.configuracao_institucional
                SET razao_social=?,cnpj=?,cnes=?,responsavel_tecnico=?,registro_conselho=?,
                    endereco=?,cidade_uf=?,telefone=?,email=?,rodape_documentos=?,
                    destinatarios=?::jsonb,revisao=revisao+1,atualizado_em=now(),atualizado_por=?
                WHERE organizacao_id=?
                """).params(razao,cnpj,cnes,rt,reg,end,cid,tel,email,rodape,destJson,autor,orgId).update();
        }
        db.sql("INSERT INTO admin.evento(organizacao_id,autor,acao) VALUES (?,?,?)")
            .params(orgId,autor,"Dados institucionais e destinatários de relatórios atualizados").update();
        return carregar(orgId,podeEditar);
    }
}

@RestController
@RequestMapping("/api/empresas/{id}/institucional")
class InstitucionalAdmin {
    private final Institucional service;
    private final JdbcClient db;

    InstitucionalAdmin(Institucional service,JdbcClient db) {
        this.service=service;
        this.db=db;
    }

    @GetMapping
    Institucional.Dados buscar(@PathVariable UUID id,@AuthenticationPrincipal Seguranca.Conta conta) {
        if (!db.sql("SELECT EXISTS(SELECT FROM admin.organizacao WHERE id=?)").param(id).query(Boolean.class).single())
            throw new Falha(NOT_FOUND,"Organização não encontrada.");
        boolean pode="ADMIN".equals(conta.perfil) || "COMERCIAL".equals(conta.perfil);
        return service.carregar(id,pode);
    }

    @PutMapping(consumes="application/json")
    Institucional.Dados salvar(@PathVariable UUID id,@RequestBody Institucional.Atualizacao req,
                               @AuthenticationPrincipal Seguranca.Conta conta) {
        return service.salvar(id,req,conta.getUsername(),true);
    }

    @ExceptionHandler(Falha.class)
    org.springframework.http.ResponseEntity<Map<String,String>> falha(Falha e) {
        return org.springframework.http.ResponseEntity.status(e.status).body(Map.of("erro",e.getMessage()));
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    org.springframework.http.ResponseEntity<Map<String,String>> jsonInvalido() {
        return org.springframework.http.ResponseEntity.badRequest().body(Map.of("erro","Confira os campos enviados."));
    }
}

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/institucional")
class InstitucionalPortal {
    private final PortalCliente portal;
    private final Institucional service;

    InstitucionalPortal(PortalCliente portal,Institucional service) {
        this.portal=portal;
        this.service=service;
    }

    private boolean podeEditar(PortalCliente.Area area) {
        return "administrador".equals(area.contexto().papel())
            || area.permissoes().contains("configurar_marca_dominios");
    }

    @GetMapping
    Institucional.Dados buscar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo) {
        var area=portal.area(conta,vinculo);
        return service.carregar(area.contexto().organizacaoId(),podeEditar(area));
    }

    @PostMapping(consumes="application/json")
    Institucional.Dados salvar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                               @RequestBody Institucional.Atualizacao req) {
        var area=portal.area(conta,vinculo);
        if (!podeEditar(area))
            throw new Falha(FORBIDDEN,"Seu perfil não pode editar os dados institucionais da organização.");
        return service.salvar(area.contexto().organizacaoId(),req,conta.getUsername(),true);
    }

    @ExceptionHandler(Falha.class)
    org.springframework.http.ResponseEntity<Map<String,String>> falha(Falha e) {
        return org.springframework.http.ResponseEntity.status(e.status).body(Map.of("erro",e.getMessage()));
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    org.springframework.http.ResponseEntity<Map<String,String>> jsonInvalido() {
        return org.springframework.http.ResponseEntity.badRequest().body(Map.of("erro","Confira os campos enviados."));
    }
}
