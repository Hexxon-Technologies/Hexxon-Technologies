package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

@Component
class ImportacoesCQ {
    private final JdbcClient db;
    ImportacoesCQ(JdbcClient db) { this.db=db; }

    record Execucao(UUID id,UUID referencia,String arquivo,int total,int incluidos,Integer linhaErro,
                    String erro,String autor,OffsetDateTime instante) {}

    List<Execucao> listar(UUID empresa,UUID unidade,String area) {
        return db.sql("""
            SELECT i.id,i.referencia,i.arquivo,i.total,i.incluidos,i.linha_erro,i.erro,p.identidade autor,i.instante
            FROM labs.cq_importacao i JOIN labs.cq_referencia r ON r.id=i.referencia
            JOIN admin.vinculo v ON v.id=i.vinculo_id JOIN admin.pessoa p ON p.id=v.pessoa_id
            WHERE r.organizacao_id=? AND r.unidade_id=? AND r.area=?
            ORDER BY i.instante DESC,i.id
            """).params(empresa,unidade,area).query(Execucao.class).list();
    }

    // A transação externa inclui o histórico. Se uma linha falhar, desfaz apenas as leituras.
    ResponseEntity<?> executar(UUID vinculo,Qualidade.Lote lote,BiConsumer<Qualidade.Entrada,UUID> gravar) {
        var id=UUID.randomUUID();
        var arquivo=lote.arquivo()==null?"Lote da API":Qualidade.texto(lote.arquivo(),255,true);
        Qualidade.exigir(!arquivo.contains("/") && !arquivo.contains("\\"),"Informe somente o nome do arquivo.");
        int total=lote.linhas().size();
        var tx=TransactionAspectSupport.currentTransactionStatus();
        var inicio=tx.createSavepoint();
        for (int i=0;i<total;i++) {
            try {
                gravar.accept(lote.linhas().get(i),id);
            } catch (Falha | DuplicateKeyException e) {
                tx.rollbackToSavepoint(inicio);
                tx.releaseSavepoint(inicio);
                String erro=e instanceof Falha?e.getMessage():"Rodada já registrada nesta data.";
                registrar(id,lote.referencia(),vinculo,arquivo,total,0,i+1,erro);
                int status=e instanceof Falha f?f.status.value():409;
                return ResponseEntity.status(status).body(Map.of("importacaoId",id,"linhaErro",i+1,
                    "erro","Registro "+(i+1)+" de "+total+". "+erro+" Nenhuma medição salva."));
            }
        }
        tx.releaseSavepoint(inicio);
        registrar(id,lote.referencia(),vinculo,arquivo,total,total,null,null);
        return ResponseEntity.ok(Map.of("importacaoId",id,"incluidos",total));
    }

    private void registrar(UUID id,UUID ref,UUID vinculo,String arquivo,int total,int incluidos,Integer linha,String erro) {
        db.sql("""
            INSERT INTO labs.cq_importacao(id,referencia,vinculo_id,arquivo,total,incluidos,linha_erro,erro)
            VALUES (?,?,?,?,?,?,?,?)
            """).params(id,ref,vinculo,arquivo,total,incluidos,linha,erro).update();
    }
}
