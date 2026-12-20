package br.com.hexxon.admin;

import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import br.com.hexxon.admin.RotinasLabs.Item;
import br.com.hexxon.admin.RotinasLabs.Pedido;
import static br.com.hexxon.admin.RotinasLabs.texto;
import static org.springframework.http.HttpStatus.*;

@Service
class EstoqueReagentes {
    private static final Set<String> CATEGORIAS=Set.of("Bioquímica","Hematologia","Imunologia","Parasitologia",
        "Microbiologia","Uroanálise","Kit Diagnóstico","Controle CQ","Calibrador","Geral");
    private static final Set<String> TEMPERATURAS=Set.of("2-8°C","15-25°C (Ambiente)","-20°C","-80°C");
    private enum Motivo { CONTAGEM_FISICA, QUEBRA, CONTAMINACAO, CORRECAO, VENCIMENTO, REVERSAO_ABERTURA, OUTRO }
    private final JdbcClient db;

    EstoqueReagentes(JdbcClient db) { this.db=db; }

    private static void exigir(boolean ok,String mensagem) {
        if (!ok) throw new Falha(BAD_REQUEST,mensagem);
    }

    private static String opcional(String valor,int limite) {
        return valor==null || valor.isBlank() ? "" : texto(valor,limite);
    }

    private static void validarData(LocalDate data,LocalDate hoje) {
        exigir(data==null || (data.getYear()>=1900 && !data.isAfter(hoje)),"Confira as datas. Não use datas futuras.");
    }

    private record Cadastro(String nome,String codigo,LocalDate prazo,String fabricante,String categoria,
                            String temperatura,String localizacao,String fornecedor,LocalDate recebimento) {
        static Cadastro informado(Pedido d) {
            exigir(d.prazo()!=null,"Informe a validade.");
            var categoria=opcional(d.categoria(),40);
            var temperatura=opcional(d.temperatura(),40);
            exigir(CATEGORIAS.contains(categoria),"Categoria inválida.");
            exigir(TEMPERATURAS.contains(temperatura),"Temperatura de armazenamento inválida.");
            return new Cadastro(texto(d.nome(),255),texto(d.codigo(),255),d.prazo(),texto(d.fabricante(),128),
                categoria,temperatura,texto(d.localizacao(),128),opcional(d.fornecedor(),128),d.recebimento());
        }

        static Cadastro atual(Item i) {
            return new Cadastro(i.nome(),i.codigo(),i.prazo(),i.fabricante(),i.categoria(),i.temperatura(),
                i.localizacao(),i.fornecedor(),i.recebimento());
        }
    }

    // Um ajuste fixa os dois saldos absolutos. Desfazer fora de ordem poderia apagar movimentações posteriores.
    Long ultimaReversivel(UUID organizacao,UUID unidade,UUID id) {
        return db.sql("""
            SELECT m.revisao FROM labs.movimento m JOIN labs.registro r ON r.id=m.registro_id
            WHERE r.organizacao_id=? AND r.unidade_id=? AND r.rotina='reagentes' AND r.id=?
              AND m.acao IN ('entrada','saida','abrir','fechar','consumo','ajuste')
              AND NOT EXISTS (SELECT FROM labs.movimento e
                              WHERE e.registro_id=m.registro_id AND e.estorno_de=m.revisao)
            ORDER BY m.revisao DESC LIMIT 1
            """).params(organizacao,unidade,id).query(Long.class).optional().orElse(null);
    }

    private record Anterior(int saldo,int emUso,LocalDate abertura,LocalDate aberturaDepois) {}

    private Anterior recuperar(PortalCliente.Contexto c,Pedido d) {
        if (!d.estornoDe().equals(ultimaReversivel(c.organizacaoId(),d.unidade(),d.id())))
            throw new Falha(CONFLICT,"Somente a última movimentação ainda válida pode ser estornada.");
        return db.sql("""
            SELECT a.saldo,a.em_uso,a.abertura,m.abertura AS abertura_depois
            FROM labs.movimento m JOIN labs.movimento a
              ON a.registro_id=m.registro_id AND a.revisao=m.revisao-1
            WHERE m.registro_id=? AND m.revisao=? AND a.saldo IS NOT NULL AND a.em_uso IS NOT NULL
            """).params(d.id(),d.estornoDe()).query(Anterior.class).optional()
            .orElseThrow(()->new Falha(CONFLICT,"Saldo anterior indisponível. Confira o histórico."));
    }

    private Item bloquear(PortalCliente.Contexto c,Pedido d) {
        Item i=db.sql(RotinasLabs.ITENS+" AND id=? FOR UPDATE")
            .params(c.organizacaoId(),d.unidade(),"reagentes",d.id()).query(Item.class).optional()
            .orElseThrow(()->new Falha(NOT_FOUND,"Lote indisponível."));
        if (d.revisao()==null || d.revisao()!=i.revisao())
            throw new Falha(CONFLICT,"Lote alterado. Atualize a lista antes de continuar.");
        return i;
    }

    // A leitura de CQ anterior usa o código do lote por associação. Uma troca alteraria o histórico.
    private void validarEdicao(Item atual,Cadastro novo) {
        if ((!novo.codigo().equals(atual.codigo()) || !novo.nome().equals(atual.nome())
                || !novo.fabricante().equals(atual.fabricante()) || !novo.prazo().equals(atual.prazo())
                || !Objects.equals(novo.recebimento(),atual.recebimento()))
                && db.sql("SELECT EXISTS (SELECT FROM labs.cq_leitura WHERE reagente_id=?)")
                .param(atual.id()).query(Boolean.class).single())
            throw new Falha(CONFLICT,"Lote vinculado ao controle de qualidade. Preserve a identificação e a validade.");
    }

    // A transação de RotinasLabs já verificou módulo, vínculo e unidade.
    UUID registrar(PortalCliente.Contexto c,Pedido d,String acao,String nota,int qtd) {
        boolean criar=acao.equals("criar");
        boolean editar=acao.equals("editar");
        exigir(criar==(d.id()==null) && (!criar || d.revisao()==null),"Confira o lote e a revisão.");
        exigir(acao.equals("estornar")==(d.estornoDe()!=null),"Confira a revisão a estornar.");
        exigir(criar || acao.equals("ajuste") || d.emUso()==null,"O saldo em uso requer movimentação.");
        if (!criar && !editar) {
            exigir(d.nome()==null && d.codigo()==null && d.prazo()==null && d.fabricante()==null
                && d.categoria()==null && d.temperatura()==null && d.localizacao()==null
                && d.fornecedor()==null && d.recebimento()==null && d.abertura()==null,
                "Para alterar o cadastro, use a edição do lote.");
        }
        LocalDate hoje=LocalDate.now();
        LocalDate data=d.data()==null ? hoje : d.data();
        validarData(data,hoje);
        Item atual=criar ? null : bloquear(c,d);
        exigir(criar || acao.equals("ajuste") || atual.encerrado()==acao.equals("reabrir"),"Ação incompatível com a situação do lote.");
        Cadastro lote=criar || editar ? Cadastro.informado(d) : Cadastro.atual(atual);
        if (editar) validarEdicao(atual,lote);
        validarData(lote.recebimento(),hoje);
        exigir(lote.recebimento()==null || (!data.isBefore(lote.recebimento()) && !lote.prazo().isBefore(lote.recebimento())),
            "Confira o recebimento, a validade e a data da movimentação.");
        boolean vencido=lote.prazo().isBefore(hoje);
        int saldo=criar ? 0 : atual.saldo();
        int emUso=criar ? 0 : atual.emUso();
        LocalDate abertura=criar || editar ? d.abertura() : atual.abertura();
        String motivo=opcional(d.motivo(),32);
        if (!motivo.isEmpty()) {
            exigir(Set.of("entrada","abrir","fechar","consumo","ajuste").contains(acao),"Ação sem motivo de movimentação.");
            try { Motivo.valueOf(motivo); }
            catch (IllegalArgumentException e) { throw new Falha(BAD_REQUEST,"Motivo de movimentação inválido."); }
        } else if (acao.equals("fechar")) motivo="REVERSAO_ABERTURA";
        int quantidade=0;
        switch (acao) {
            case "criar" -> {
                exigir(d.quantidade()!=null && d.emUso()!=null,"Informe os dois saldos iniciais.");
                saldo=qtd;
                emUso=d.emUso();
                quantidade=qtd;
            }
            case "entrada" -> {
                exigir(qtd>0,"Informe uma quantidade positiva.");
                exigir(!vencido,"Lote vencido não aceita entrada.");
                quantidade=qtd;
                saldo+=quantidade;
            }
            case "abrir","fechar" -> {
                exigir(!vencido,"Lote vencido não permite abrir ou retornar unidades.");
                exigir(d.quantidade()==null || qtd==1,"A abertura e o retorno são unitários.");
                int transferir=acao.equals("abrir") ? 1 : -1;
                emUso+=transferir;
                saldo-=transferir;
                quantidade=1;
            }
            case "consumo" -> {
                exigir(qtd>0,"Informe uma quantidade positiva.");
                exigir(!vencido || Set.of("VENCIMENTO","OUTRO").contains(motivo),"Justifique o descarte do lote vencido.");
                exigir(abertura==null || !data.isBefore(abertura),"O consumo não pode anteceder a abertura.");
                emUso-=qtd;
                quantidade=qtd;
            }
            case "ajuste" -> {
                exigir(!motivo.isEmpty() && d.quantidade()!=null && d.emUso()!=null,"Informe os dois saldos e o motivo do ajuste.");
                saldo=qtd;
                emUso=d.emUso();
            }
            case "estornar" -> {
                exigir(!nota.isEmpty() && qtd==0,"Informe o motivo do estorno, sem quantidade.");
                var anterior=recuperar(c,d);
                saldo=anterior.saldo();
                emUso=anterior.emUso();
                if (Objects.equals(abertura,anterior.aberturaDepois())) abertura=anterior.abertura();
            }
            case "editar","encerrar","reabrir" -> exigir(qtd==0,"Altere o saldo pela movimentação.");
            default -> throw new Falha(BAD_REQUEST,"Ação desconhecida para o estoque.");
        }
        exigir(saldo>=0 && emUso>=0 && saldo<=100000000 && emUso<=100000000,"Quantidade incompatível com o saldo.");
        if (abertura==null && emUso>0) {
            exigir(!editar && !acao.equals("estornar"),"Mantenha a data de abertura enquanto houver unidades em uso.");
            abertura=data;
        }
        validarData(abertura,hoje);
        exigir(abertura==null || (!abertura.isAfter(lote.prazo())
            && (lote.recebimento()==null || !abertura.isBefore(lote.recebimento()))),
            "A abertura deve ficar entre o recebimento e a validade.");
        long revisao=criar ? 1 : atual.revisao()+1;
        UUID id=d.id();
        if (criar) {
            id=db.sql("""
                INSERT INTO labs.registro(organizacao_id,unidade_id,rotina,nome,codigo,prazo,saldo,em_uso,
                    fabricante,categoria,temperatura,localizacao,fornecedor,recebimento,abertura)
                VALUES (?,?,'reagentes',?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id
                """).params(c.organizacaoId(),d.unidade(),lote.nome(),lote.codigo(),lote.prazo(),saldo,emUso,
                    lote.fabricante(),lote.categoria(),lote.temperatura(),lote.localizacao(),lote.fornecedor(),
                    lote.recebimento(),abertura).query(UUID.class).single();
        } else {
            db.sql("""
                UPDATE labs.registro SET nome=?,codigo=?,prazo=?,saldo=?,em_uso=?,fabricante=?,categoria=?,
                    temperatura=?,localizacao=?,fornecedor=?,recebimento=?,abertura=?,encerrado=?,revisao=? WHERE id=?
                """).params(lote.nome(),lote.codigo(),lote.prazo(),saldo,emUso,lote.fabricante(),lote.categoria(),
                    lote.temperatura(),lote.localizacao(),lote.fornecedor(),lote.recebimento(),abertura,
                    acao.equals("encerrar") || (atual.encerrado() && acao.equals("ajuste")),revisao,id).update();
        }
        db.sql("""
            INSERT INTO labs.movimento(envio,registro_id,revisao,vinculo_id,acao,quantidade,prazo,nota,data,
                                       saldo,em_uso,estorno_de,abertura,motivo,cadastro)
            SELECT ?,id,revisao,?,?,?,prazo,?,?,saldo,em_uso,?,abertura,?,
                jsonb_build_object('nome',nome,'codigo',codigo,'fabricante',fabricante,'categoria',categoria,
                    'temperatura',temperatura,'localizacao',localizacao,'fornecedor',fornecedor,'recebimento',recebimento)
            FROM labs.registro WHERE id=?
            """).params(d.envio(),c.vinculoId(),acao,quantidade,nota,data,d.estornoDe(),motivo.isEmpty()?null:motivo,id).update();
        return id;
    }
}
