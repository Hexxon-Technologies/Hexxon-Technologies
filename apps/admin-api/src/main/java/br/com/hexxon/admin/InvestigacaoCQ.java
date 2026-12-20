package br.com.hexxon.admin;

import java.util.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static org.springframework.http.HttpStatus.*;
import static br.com.hexxon.admin.GestaoEmpresaService.Falha;

@Service
class InvestigacaoCQ {
    record Pedido(Assistencia.Recorte serie,UUID medicao) {}
    record Evidencia(String origem,String registro,String pergunta) {}
    record Caso(LocalDate data,int revisao,List<String> sinais,List<Evidencia> evidencias) {}
    private final Qualidade cq;
    private final JdbcClient db;
    private final PortalCliente portal;

    InvestigacaoCQ(Qualidade cq,JdbcClient db,PortalCliente portal) {
        this.cq=cq;
        this.db=db;
        this.portal=portal;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Caso investigar(PortalCliente.Conta conta,UUID vinculo,UUID unidade,Pedido pedido) {
        Qualidade.exigir(pedido!=null && pedido.serie()!=null && unidade!=null &&
            unidade.equals(pedido.serie().unidade()),"Confira a unidade da série.");
        var area=portal.area(conta,vinculo);
        var org=area.contexto().organizacaoId();
        var s=pedido.serie();
        var linhas=cq.serie(conta,vinculo,unidade,s.referencia(),s.inicio(),s.fim()).resultados();
        Assistencia.conferir(linhas,s);
        var linha=linhas.stream().filter(x->x.atual().id().equals(pedido.medicao())).findFirst()
            .orElseThrow(()->new Falha(NOT_FOUND,"Medição fora da série."));
        Qualidade.exigir(!linha.sinais().isEmpty(),"Escolha uma medição sinalizada.");
        var alvo=linha.atual();
        int pos=linhas.indexOf(linha);
        var anteriores=linhas.subList(Math.max(0,pos-10),pos);
        long repetidos=anteriores.stream().filter(x->!Collections.disjoint(x.sinais(),linha.sinais())).count();
        var itens=new ArrayList<Evidencia>();
        itens.add(new Evidencia("Histórico da referência",
            pos==0?"Sem leituras anteriores no período.": "Leituras anteriores com ao menos um sinal em comum no período · "+repetidos+" de "+anteriores.size()+".",
            repetidos>0?"O padrão se repete em outras rodadas ou níveis?":"Há registros anteriores fora deste período que ajudem a comparar a ocorrência?"));
        if (linha.pendente() || linha.posStatus()!=null)
            itens.add(new Evidencia("Pós-calibração",linha.pendente()?"Pendente na revisão consultada.":"Situação registrada · "+linha.posStatus()+".",
                "O histórico de calibração corresponde à rodada e à revisão em análise?"));
        if (area.modulosLabs().contains("estoque_reagentes")) {
            String lote="Nenhum lote de reagente vinculado à medição.";
            if (alvo.reagenteId()!=null) {
                String codigo=db.sql("""
                    SELECT codigo FROM labs.registro WHERE id=? AND organizacao_id=? AND unidade_id=? AND rotina='reagentes'
                    """).params(alvo.reagenteId(),org,unidade).query(String.class).optional().orElse(null);
                if (codigo!=null) {
                    var usos=anteriores.stream().filter(x->alvo.reagenteId().equals(x.atual().reagenteId())).toList();
                    lote="Lote "+codigo+" · "+usos.size()+" de "+anteriores.size()+" leituras anteriores com este lote. Dessas, "+
                        usos.stream().filter(x->!x.sinais().isEmpty()).count()+" com sinal.";
                }
            }
            itens.add(new Evidencia("Reagente",lote,"Houve mudança de lote ou abertura de frasco perto do primeiro sinal?"));
        }
        if (area.modulosLabs().contains("manutencao_temperaturas")) {
            var manutencoes=db.sql("""
                SELECT DISTINCT ON (r.id) r.codigo,m.data,m.cadastro->>'tipo' tipo
                FROM labs.cq_referencia ref
                JOIN labs.registro r USING (organizacao_id,unidade_id)
                JOIN labs.movimento m ON m.registro_id=r.id
                WHERE ref.id=? AND ref.organizacao_id=? AND ref.unidade_id=?
                AND r.rotina='equipamentos' AND NOT r.manutencao_anulada AND btrim(ref.equipamento)<>''
                AND lower(btrim(ref.equipamento)) IN (lower(btrim(r.codigo)),lower(btrim(r.nome)))
                AND m.data<=? AND m.acao IN ('criar','encerrar','importar')
                ORDER BY r.id,m.data DESC,m.revisao DESC LIMIT 2
                """).params(s.referencia(),org,unidade,alvo.data()).query((rs,n)->rs.getString("codigo")+" · "+
                    Objects.toString(rs.getString("tipo"),"Manutenção")+" em "+
                    rs.getObject("data",LocalDate.class).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))).list();
            itens.add(new Evidencia("Equipamento",switch(manutencoes.size()){
                case 0 -> "Sem manutenção identificada pelo nome ou código até a data.";
                case 1 -> "Última manutenção encontrada por nome ou código · "+manutencoes.getFirst()+".";
                default -> "Mais de uma ficha compatível. Confirme o patrimônio.";
            },"O patrimônio e a sequência de horários confirmam alguma intervenção antes do sinal?"));
            var desvios=db.sql("""
                SELECT count(*) FROM labs.cq_referencia r
                JOIN labs.temperatura_ponto p USING (organizacao_id,unidade_id)
                JOIN labs.temperatura_medicao m ON m.ponto_id=p.id AND m.organizacao_id=p.organizacao_id AND m.unidade_id=p.unidade_id
                WHERE r.id=? AND r.organizacao_id=? AND r.unidade_id=? AND lower(p.area)=lower(r.area)
                AND NOT m.anulada AND m.situacao='NAO_CONFORME' AND m.data=?
                """).params(s.referencia(),org,unidade,alvo.data()).query(Long.class).single();
            itens.add(new Evidencia("Temperatura","Desvios na mesma área e data · "+desvios+".",
                "Os pontos monitorados correspondem ao local de armazenamento ou de uso do material?"));
        }
        return new Caso(alvo.data(),alvo.revisao(),linha.sinais(),itens);
    }
}
