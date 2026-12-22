package br.com.hexxon.admin;

import java.util.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static java.util.UUID.randomUUID;

class MateriaisCQTest {
    @Test void posicaoNaoECanal() {
        var itens=CobasMiraParser.parse("""
            PATIENT RESULTS
            INTERIM REPORT
            1 PATIENT: PRO IN
            GLIC 98 mg/dl
            ****
            PATIENT RESULTS
            1 PATIENT: PRO IN
            GLIC 98 mg/dl
            GLI2 104 mg/dl
            2 PATIENT: PRO IN 2
            COL2 182 mg/dl
            """).itens();
        assertEquals(4,itens.size());
        assertTrue(itens.getFirst().intermediario());
        assertFalse(itens.get(1).intermediario());
        assertEquals(0,InterfaceamentoMaquinas.canal(itens.get(1).identificador()));
        assertEquals(2,InterfaceamentoMaquinas.canal(itens.getLast().identificador()));
        assertEquals(1,InterfaceamentoMaquinas.canal("PRO IN N1"));
        assertEquals(-1,InterfaceamentoMaquinas.canal("PRO IN 12"));
        assertEquals("GLI2",itens.get(2).exame());
        assertEquals(itens.get(1).bloco(),itens.get(2).bloco());
        assertNotEquals(itens.get(1).bloco(),itens.get(3).bloco());
    }

    @Test void fronteirasDoMotorLegado() {
        assertTrue(Qualidade.sinais(List.of(2d)).isEmpty());
        assertEquals(List.of("1-2s"),Qualidade.sinais(List.of(3d)));
        assertTrue(Qualidade.sinais(List.of(2.1,3.1)).containsAll(List.of("1-2s","1-3s","2-2s")));
        assertTrue(Qualidade.sinais(List.of(-2.1,2.1)).contains("R-4s"));
        assertTrue(Qualidade.sinais(Collections.nCopies(4,-1.1)).contains("4-1s"));
        assertTrue(Qualidade.sinais(Collections.nCopies(10,.1)).contains("10x"));
    }

    @Test @EnabledIfEnvironmentVariable(named="HX_CQ_TEST_URL",matches="jdbc:postgresql://127[.]0[.]0[.]1:.*")
    void rotinaEmPostgresDescartavel() {
        var ds=new DriverManagerDataSource(System.getenv("HX_CQ_TEST_URL"),System.getenv("USER"),System.getenv("HX_CQ_TEST_PASSWORD"));
        new TransactionTemplate(new DataSourceTransactionManager(ds)).executeWithoutResult(tx->{
            tx.setRollbackOnly();
            var db=JdbcClient.create(ds);
            UUID o=randomUUID(),u=randomUUID(),p=randomUUID(),v=randomUUID(),m=randomUUID();
            db.sql("INSERT INTO admin.organizacao(id,nome,endereco,tipo) VALUES(?,'Teste',?,'empresa')").params(o,"cq"+o.toString().substring(0,8)).update();
            db.sql("INSERT INTO admin.unidade(id,organizacao_id,nome) VALUES(?,?,'A')").params(u,o).update();
            db.sql("INSERT INTO admin.pessoa(id,identidade) VALUES(?,?)").params(p,p.toString()).update();
            db.sql("INSERT INTO admin.vinculo(id,organizacao_id,pessoa_id,papel) VALUES(?,?,?,'administrador')").params(v,o,p).update();
            db.sql("INSERT INTO labs.interfaceamento_maquina(id,organizacao_id,unidade_id,nome,modelo,token_hash,token_prefixo) VALUES(?,?,?,'MIRA','COBAS_MIRA',?,'teste')").params(m,o,u,m.toString()).update();
            db.sql("SET LOCAL ROLE hx_cadastro").update();
            var c=new PortalCliente.Contexto(v,o,"Teste",u,"A","administrador","","",true);
            var rotinas=mock(RotinasLabs.class);
            var portal=mock(PortalCliente.class);
            when(rotinas.qualidade(null,v,u)).thenReturn(c);
            when(rotinas.acesso(null,v,"equipamentos")).thenReturn(c);
            for(String a:List.of("registrar_cq","corrigir_cq","anular_cq")) when(rotinas.qualidade(null,v,u,a)).thenReturn(c);
            when(portal.area(null,v)).thenReturn(new PortalCliente.Area(c,List.of("registrar_cq"),List.of("controle_qualidade","manutencao_temperaturas"),true,false));
            var cat=new CatalogoCQ(db);
            var cadastro=new MateriaisCQ(db,rotinas,cat);
            var cq=new Qualidade(rotinas,db,cat,null);
            var api=new InterfaceamentoMaquinas(rotinas,portal,cq,db,new ObjectMapper());
            var d=LocalDate.now();
            var ontem=d.minusDays(1);
            var alvo=BigDecimal.valueOf(100);
            var dp=BigDecimal.valueOf(5);
            var e=cadastro.codigo(null,v,u,new MateriaisCQ.Codigo(null,"Glicose","mg/dL",m,"GLIC",ontem,0)).get("id");
            var mat=cadastro.criar(null,v,u,new MateriaisCQ.Material(null,"A","123","Teste",d.plusYears(1),m,1,null,ontem,null,null)).get("id");
            var ref=cadastro.versao(null,v,u,new MateriaisCQ.Versao(mat,e,alvo,dp,ontem,null,null,null)).get("id");
            assertThrows(GestaoEmpresaService.Falha.class,()->cadastro.versao(null,v,u,new MateriaisCQ.Versao(mat,e,alvo,dp,d,null,null,null)));
            var versao=cadastro.versao(null,v,u,new MateriaisCQ.Versao(mat,e,alvo,dp,d,null,ref,"Teste")).get("id");
            api.ingestarManual(null,v,m,new InterfaceamentoMaquinas.IngestManual(u,
                "2 PATIENT: TESTE 001\nGLIC <=0,50 mg/dl\nGLI2 91 mg/dl",false));
            var txt=new InterfaceamentoMaquinas.IngestManual(u,"INTERIM REPORT\n1 PATIENT: PRO IN\nGLIC 120 mg/dl\n****\n1 PATIENT: PRO IN\nGLIC 120 mg/dl\nGLI2 91 mg/dl",false);
            api.ingestarManual(null,v,m,txt);
            assertEquals(true,api.ingestarManual(null,v,m,txt).get("reenvio"));
            var fila=api.detalhe(null,v,m,u,null);
            assertEquals(2,fila.gruposCq().size());
            var g=fila.gruposCq().stream().filter(x->x.exame().equals("GLIC")).findFirst().orElseThrow();
            assertEquals(versao,g.referenciaSugeridaId());
            assertNull(fila.gruposCq().stream().filter(x->x.exame().equals("GLI2")).findFirst().orElseThrow().referenciaSugeridaId());
            var ids=new HashSet<UUID>();
            fila.gruposCq().forEach(x->ids.add(x.leituras().getFirst().id()));
            fila.gruposPacientes().forEach(pac -> pac.exames().forEach(x -> ids.add(x.leituras().getFirst().id())));
            var pedido=new InterfaceamentoMaquinas.ConfirmacaoPedido(u,d,"teste",true,Map.of(),Map.of(g.chave(),versao),Map.of(g.chave(),dp),Map.of(),ids,randomUUID());
            var recibo=api.conferir(null,v,m,pedido);
            assertEquals(1,recibo.cqEnviados());
            var completo=PdfPacientesCobasTest.texto(api.pdfPacientes(null,v,m,recibo.loteId(),u,false,false).getBody());
            assertTrue(completo.contains("GLICOSE: <= 0.50 mg/dl") && completo.contains("GLI2: 91 mg/dl"),completo);
            assertFalse(completo.contains("PRO IN"));
            var limpa=PdfPacientesCobasTest.texto(api.pdfPacientes(null,v,m,recibo.loteId(),u,true,true).getBody());
            assertTrue(limpa.contains("TESTE 001") && limpa.contains("GLICOSE:") && !limpa.contains("mg/dl"),limpa);
            assertEquals(recibo,api.conferir(null,v,m,pedido));
            var retidos=api.detalhe(null,v,m,u,null).gruposCq();
            assertEquals(1,retidos.size());
            assertEquals(mat,retidos.getFirst().leituras().getFirst().materialEscolhido());
            var h=cq.historico(null,v,u,"bioquimica",d,d).getFirst();
            assertTrue(h.sinais().contains("1-3s"));
            assertEquals(dp,h.atual().cvLimite());
            var id=h.atual().id();
            cadastro.evento(null,v,u,new MateriaisCQ.Acao(versao,d,id,1,"Investigação","Teste"));
            assertFalse(((List<?>)cadastro.listar(null,v,u,d,d).get("acoes")).isEmpty());
            cq.alterar(null,v,u,new Qualidade.Alteracao(versao,id,1,"Correção",alvo,null,"",null,null,dp));
            assertEquals(2,cq.serie(null,v,u,versao,d,d).resultados().getFirst().historico().size());
            for(String motivo:List.of("","repetir")) {
                var linha=new Qualidade.Entrada(d,"CQ-2",alvo,null,"",dp,motivo,id);
                var lote=new Qualidade.Lote(versao,List.of(linha),null,null);
                if(motivo.isEmpty()) assertThrows(GestaoEmpresaService.Falha.class,()->cq.incluir(null,v,u,lote));
                else cq.incluir(null,v,u,lote);
            }
            assertEquals(2,cq.historico(null,v,u,"bioquimica",d,d).size());
            var outra=cq.historico(null,v,u,"bioquimica",d,d).stream().filter(x->!x.atual().id().equals(id)).findFirst().orElseThrow().atual();
            cq.alterar(null,v,u,new Qualidade.Alteracao(versao,outra.id(),1,"Revisar ponto",BigDecimal.valueOf(114),null,"",null,null,dp));
            cq.alterar(null,v,u,new Qualidade.Alteracao(versao,id,2,"Correção anterior",BigDecimal.valueOf(115),null,"",null,null,dp));
            var seguinte=cq.serie(null,v,u,versao,d,d).resultados().getLast();
            assertTrue(seguinte.sinais().contains("2-2s"));
            assertEquals(3,seguinte.atual().revisao());
            cq.anular(null,v,u,new Qualidade.Anulacao(versao,outra.id(),3,"Teste",true));
            assertEquals(dp,cq.serie(null,v,u,versao,d,d).anuladas().getFirst().atual().cvLimite());
            var b=cadastro.criar(null,v,u,new MateriaisCQ.Material(null,"B","999","Teste",d.plusYears(1),m,2,null,d,null,null)).get("id");
            var refB=cadastro.versao(null,v,u,new MateriaisCQ.Versao(b,e,alvo,dp,d,null,null,null)).get("id");
            cadastro.evento(null,v,u,new MateriaisCQ.Acao(refB,d,null,null,"Não realizado",""));
            api.ingestarManual(null,v,m,new InterfaceamentoMaquinas.IngestManual(u,
                "1 PATIENT: PRO IN\nGLIC 110 mg/dl\n2 PATIENT: PRO IN 2\nGLIC 100 mg/dl",false));
            var next=api.detalhe(null,v,m,u,null);
            assertTrue(next.gruposCq().stream().filter(x->x.identificador().equals("PRO IN")).allMatch(x->x.referenciaSugeridaId()==null));
            assertEquals(refB,next.gruposCq().stream().filter(x->x.identificador().equals("PRO IN 2")).findFirst().orElseThrow().referenciaSugeridaId());
            assertThrows(GestaoEmpresaService.Falha.class,()->cq.incluir(null,v,u,new Qualidade.Lote(refB,
                List.of(new Qualidade.Entrada(d,"sem limite",alvo,null,"")),null,null)));
            var conflito=new InterfaceamentoMaquinas.IngestManual(u,
                "INTERIM REPORT\n3 PATIENT: PRO IN 2\nGLIC 91 mg/dl\n****\n3 PATIENT: PRO IN 2\nGLIC 99 mg/dl",false);
            api.ingestarManual(null,v,m,conflito);
            var lista=api.detalhe(null,v,m,u,null).gruposCq().stream().flatMap(x->x.leituras().stream()).toList();
            var parcial=lista.stream().filter(x->x.intermediario()).findFirst().orElseThrow();
            assertTrue(lista.stream().anyMatch(parcial::parcialDe));
            assertThrows(GestaoEmpresaService.Falha.class,()->api.revisarParcial(null,v,m,
                new InterfaceamentoMaquinas.RevisaoParcial(u,parcial.id(),"")));
            api.revisarParcial(null,v,m,new InterfaceamentoMaquinas.RevisaoParcial(u,parcial.id(),"Conferido com a impressão final"));
            assertFalse(api.detalhe(null,v,m,u,null).gruposCq().stream().flatMap(x->x.leituras().stream()).anyMatch(x->x.intermediario()));
            var novo=cadastro.criar(null,v,u,new MateriaisCQ.Material(null,"B2","1000","Teste",d.plusYears(1),m,2,null,d.plusDays(1),null,b)).get("id");
            assertTrue(cq.referencias(null,v,u).stream().noneMatch(r->novo.equals(r.materialId())));
            assertEquals(d,cq.buscar(null,v,u,refB).fim());
            assertThrows(GestaoEmpresaService.Falha.class,()->cadastro.codigo(null,v,u,
                new MateriaisCQ.Codigo(null,"Outro exame","mg/dL",m,"glic",d,0)));
        });
    }
}
