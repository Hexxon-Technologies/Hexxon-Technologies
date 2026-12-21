package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import static br.com.hexxon.admin.RotinasLabs.texto;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/rotinas/equipamentos")
class Manutencao {
    private final RotinasLabs rotinas;
    private final JdbcClient db;
    private static final String FICHAS="""
        SELECT id,nome,codigo,prazo,encerrado,revisao,fabricante,modelo,serie,localizacao,
               manutencao_tipo AS tipo,manutencao_tecnico AS tecnico,manutencao_data AS realizada,
               manutencao_anulada AS anulada
        FROM labs.registro WHERE organizacao_id=? AND unidade_id=? AND rotina='equipamentos'
        """;
    private static final Set<String> TIPOS=Set.of("Preventiva","Corretiva","Calibração");

    Manutencao(RotinasLabs rotinas,JdbcClient db) {
        this.rotinas=rotinas;
        this.db=db;
    }

    record Ficha(UUID id,String nome,String codigo,LocalDate prazo,boolean encerrado,long revisao,
                 String fabricante,String modelo,String serie,String localizacao,String tipo,
                 String tecnico,LocalDate realizada,boolean anulada) {}
    record MaquinaSugestao(UUID id,String nome,String localizacao,String modelo) {}
    record Agenda(List<RotinasLabs.Unidade> unidades,UUID unidade,LocalDate hoje,List<Ficha> itens,
                  boolean podeCancelar,List<MaquinaSugestao> maquinasInterfaceamento) {}
    record Evento(long revisao,String acao,LocalDate prazo,LocalDate data,String nota,String autor,
                  OffsetDateTime instante,String nome,String codigo,String tipo,String tecnico,
                  String fabricante,String modelo,String serie,String localizacao,Boolean encerrado) {}
    record Pedido(UUID envio,UUID unidade,UUID id,Long revisao,String acao,String nome,String codigo,
                  String fabricante,String modelo,String serie,String localizacao,String tipo,
                  String tecnico,LocalDate prazo,LocalDate data,String nota) {}

    @GetMapping
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Agenda listar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                         @RequestParam(required=false) UUID unidade) {
        var c=rotinas.acesso(conta,vinculo,"equipamentos");
        var unidades=rotinas.unidades(c);
        if (unidade==null && !unidades.isEmpty()) unidade=unidades.get(0).id();
        rotinas.validarUnidade(unidades,unidade);
        var fichas=db.sql(FICHAS+" ORDER BY manutencao_anulada,encerrado,prazo,nome,id")
            .params(c.organizacaoId(),unidade).query(Ficha.class).list();
        var maquinas=db.sql("""
            SELECT id,nome,localizacao,
                   CASE modelo WHEN 'COBAS_MIRA' THEN 'COBAS MIRA' ELSE modelo END AS modelo
            FROM labs.interfaceamento_maquina
            WHERE organizacao_id=? AND unidade_id=? AND ativo
            ORDER BY nome
            """).params(c.organizacaoId(),unidade).query(MaquinaSugestao.class).list();
        return new Agenda(unidades,unidade,LocalDate.now(),fichas,"administrador".equals(c.papel()),maquinas);
    }

    @GetMapping("/{id}/historico")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<Evento> historico(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                 @PathVariable UUID id,@RequestParam UUID unidade) {
        var c=rotinas.acesso(conta,vinculo,"equipamentos");
        rotinas.validarUnidade(rotinas.unidades(c),unidade);
        return db.sql("""
            SELECT m.revisao,m.acao,m.prazo,m.data,m.nota,p.identidade autor,m.instante,
                   m.cadastro->>'nome' nome,m.cadastro->>'codigo' codigo,m.cadastro->>'tipo' tipo,
                   m.cadastro->>'tecnico' tecnico,m.cadastro->>'fabricante' fabricante,
                   m.cadastro->>'modelo' modelo,m.cadastro->>'serie' serie,m.cadastro->>'localizacao' localizacao,
                   (m.cadastro->>'encerrado')::boolean encerrado
            FROM labs.movimento m JOIN labs.registro r ON r.id=m.registro_id
            JOIN admin.vinculo v ON v.id=m.vinculo_id AND v.organizacao_id=r.organizacao_id
            JOIN admin.pessoa p ON p.id=v.pessoa_id
            WHERE r.organizacao_id=? AND r.unidade_id=? AND r.rotina='equipamentos' AND r.id=?
            ORDER BY m.revisao DESC
            """).params(c.organizacaoId(),unidade,id).query(Evento.class).list();
    }

    private static void exigir(boolean ok,String mensagem) {
        if (!ok) throw new Falha(BAD_REQUEST,mensagem);
    }

    private static String opcional(String valor,int limite) {
        return valor==null || valor.isBlank() ? "" : texto(valor,limite);
    }

    private static void validarData(LocalDate data) {
        exigir(data==null || (data.getYear()>=1900 && data.getYear()<=9999),"Confira a data.");
    }

    private Ficha bloquear(PortalCliente.Contexto c,Pedido d) {
        var atual=db.sql(FICHAS+" AND id=? FOR UPDATE").params(c.organizacaoId(),d.unidade(),d.id())
            .query(Ficha.class).optional().orElseThrow(()->new Falha(NOT_FOUND,"Equipamento indisponível."));
        if (d.revisao()==null || d.revisao()!=atual.revisao())
            throw new Falha(CONFLICT,"A ficha foi alterada. Atualize a lista antes de continuar.");
        return atual;
    }

    private void conferirCodigo(UUID org,UUID unidade,UUID id,String codigo) {
        // Serializa o cadastro por patrimônio, inclusive com nomes distintos. Não descarta fichas legadas.
        db.sql("SELECT pg_advisory_xact_lock(hashtextextended(?::text || ':' || upper(?), 0))")
            .params(unidade,codigo).query((rs,n)->true).single();
        if (db.sql("""
            SELECT EXISTS (SELECT FROM labs.registro WHERE organizacao_id=? AND unidade_id=?
              AND rotina='equipamentos' AND upper(codigo)=upper(?) AND id<>?)
            """).params(org,unidade,codigo,id).query(Boolean.class).single())
            throw new Falha(CONFLICT,"Esse patrimônio já existe na unidade. Consulte a ficha do equipamento.");
    }

    @PostMapping
    @Transactional
    public Map<String,UUID> salvar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                 @RequestBody Pedido d) {
        var c=rotinas.acesso(conta,vinculo,"equipamentos");
        rotinas.validarUnidade(rotinas.unidades(c),d.unidade());
        String acao=texto(d.acao(),12);
        String nota=opcional(d.nota(),240);
        boolean criar=acao.equals("criar");
        boolean ficha=criar || acao.equals("editar");
        boolean concluir=acao.equals("encerrar");
        boolean cancelar=acao.equals("cancelar");
        boolean restaurar=acao.equals("restaurar");
        if ((cancelar || restaurar) && !"administrador".equals(c.papel()))
            throw new Falha(FORBIDDEN,"Somente a administração da empresa pode cancelar ou restaurar fichas.");
        exigir(d.envio()!=null && criar==(d.id()==null) && (!criar || d.revisao()==null),"Confira o envio e a ficha.");
        validarData(d.prazo());
        validarData(d.data());
        exigir(d.data()==null || ((criar || concluir) && !d.data().isAfter(LocalDate.now())),
            "A realização deve ter ocorrido até hoje.");
        exigir(ficha || (d.nome()==null && d.codigo()==null && d.fabricante()==null && d.modelo()==null &&
            d.serie()==null && d.localizacao()==null),"Edite os dados do equipamento na ficha.");
        exigir(!acao.equals("editar") || d.prazo()==null,"Use Reagendar para alterar a previsão.");
        exigir(!(cancelar || restaurar) || !nota.isEmpty(),"Informe o motivo.");
        exigir(!cancelar || d.prazo()==null,"Cancelamento não altera a previsão.");

        Ficha atual=criar ? null : bloquear(c,d);
        UUID id=criar ? UUID.randomUUID() : d.id();
        if (!criar) {
            exigir(atual.anulada()==restaurar,"Confira se a ficha está cancelada.");
            if (!(cancelar || restaurar || ficha))
                exigir(atual.encerrado()==acao.equals("reabrir"),"Ação incompatível com a situação da manutenção.");
        }
        String nome=ficha ? texto(d.nome(),100) : atual.nome();
        String codigo=ficha ? texto(d.codigo(),60) : atual.codigo();
        if (criar || !codigo.equals(atual.codigo())) conferirCodigo(c.organizacaoId(),d.unidade(),id,codigo);
        String fabricante=criar || d.fabricante()!=null ? opcional(d.fabricante(),128) : atual.fabricante();
        String modelo=criar || d.modelo()!=null ? opcional(d.modelo(),100) : atual.modelo();
        String serie=criar || d.serie()!=null ? opcional(d.serie(),100) : atual.serie();
        String local=criar || d.localizacao()!=null ? opcional(d.localizacao(),128) : atual.localizacao();
        String tecnico=d.tecnico()!=null ? opcional(d.tecnico(),100) : criar ? "" : atual.tecnico();
        String tipo=d.tipo()!=null ? texto(d.tipo(),24) : criar ? "Não informado" : atual.tipo();
        exigir(TIPOS.contains(tipo) || ("Não informado".equals(tipo) && d.tipo()==null),"Selecione um tipo de manutenção.");
        exigir(!cancelar || (d.tipo()==null && d.tecnico()==null),"Cancelamento não altera a ficha.");
        LocalDate realizada=criar ? d.data() : atual.realizada();
        LocalDate prazo=d.prazo();
        boolean encerrado=false;
        switch (acao) {
            case "criar" -> {
                encerrado=prazo==null && realizada!=null;
                if (encerrado) prazo=realizada;
            }
            case "editar","cancelar" -> {
                encerrado=cancelar || atual.encerrado();
                prazo=atual.prazo();
            }
            case "encerrar" -> {
                realizada=d.data()!=null ? d.data() : LocalDate.now();
                exigir(atual.realizada()==null || !realizada.isBefore(atual.realizada()),
                    "A data não pode anteceder a última manutenção.");
                encerrado=prazo==null;
                if (encerrado) prazo=atual.prazo();
            }
            case "agendar","reabrir","restaurar" -> {
                if (prazo==null && acao.equals("reabrir")) prazo=atual.prazo();
            }
            default -> throw new Falha(BAD_REQUEST,"Ação de manutenção desconhecida.");
        }
        exigir(prazo!=null,"Informe a data prevista.");
        exigir(encerrado || realizada==null || prazo.isAfter(realizada),"A próxima manutenção deve ser posterior à realização.");
        if (criar) {
            db.sql("""
                INSERT INTO labs.registro(id,organizacao_id,unidade_id,rotina,saldo,nome,codigo,prazo,encerrado,
                    fabricante,modelo,serie,localizacao,manutencao_tipo,manutencao_tecnico,manutencao_data)
                VALUES (?,?,?,'equipamentos',0,?,?,?,?,?,?,?,?,?,?,?)
                """).params(id,c.organizacaoId(),d.unidade(),nome,codigo,prazo,encerrado,
                    fabricante,modelo,serie,local,tipo,tecnico,realizada).update();
        } else {
            db.sql("""
                UPDATE labs.registro SET revisao=revisao+1,nome=?,codigo=?,prazo=?,encerrado=?,fabricante=?,
                    modelo=?,serie=?,localizacao=?,manutencao_tipo=?,manutencao_tecnico=?,
                    manutencao_data=?,manutencao_anulada=? WHERE id=? AND unidade_id=? AND organizacao_id=?
                """).params(nome,codigo,prazo,encerrado,fabricante,modelo,serie,local,tipo,tecnico,realizada,
                    cancelar,id,d.unidade(),c.organizacaoId()).update();
        }
        db.sql("""
            INSERT INTO labs.movimento(envio,registro_id,revisao,vinculo_id,acao,quantidade,prazo,nota,data,cadastro)
            SELECT ?,id,revisao,?,?,0,prazo,?,?,jsonb_build_object('nome',nome,'codigo',codigo,'tipo',manutencao_tipo,
                   'tecnico',manutencao_tecnico,'modelo',modelo,'serie',serie,'fabricante',fabricante,
                   'localizacao',localizacao,'encerrado',encerrado)
            FROM labs.registro WHERE id=?
            """).params(d.envio(),vinculo,acao,nota,criar || concluir ? realizada : null,id).update();
        return Map.of("id",id);
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<Map<String,String>> repetido() {
        return ResponseEntity.status(CONFLICT).body(Map.of("erro","Cadastro ou envio repetido. Atualize a lista."));
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> erro(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));
    }
}
