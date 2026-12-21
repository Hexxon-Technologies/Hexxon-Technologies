package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import static br.com.hexxon.admin.Qualidade.exigir;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/assistente")
class ResumosIA {
    static final String SSE_UTF8="text/event-stream;charset=UTF-8";
    static final String AVISO="Conteúdo assistivo para revisão humana. Não altera decisões nem substitui conferência técnica.";
    private static final DateTimeFormatter DATA_BR=DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final Map<String,String> FONTES=Map.ofEntries(
        Map.entry("medicoes","Medições de CQ"),
        Map.entry("referencias","Referências"),
        Map.entry("pendencias","Pendências de CQ"),
        Map.entry("importacoes","Importações de CQ"),
        Map.entry("qualidade","Revisões documentais"),
        Map.entry("hematologia","Hematologia"),
        Map.entry("sedimento","Sedimento"),
        Map.entry("documentos","Relatórios de CQ"),
        Map.entry("relatorios","Relatórios V2"),
        Map.entry("reagentes","Reagentes"),
        Map.entry("equipamentos","Equipamentos"),
        Map.entry("temperatura","Temperatura"),
        Map.entry("estoque_legado","Estoque do LabBio"),
        Map.entry("organizacao","Organização"),
        Map.entry("ia_chat","Chat do Labs"),
        Map.entry("ia_voz","Voz"),
        Map.entry("ia_causas","Investigação de CQ"),
        Map.entry("ia_cq","Assistência de CQ"),
        Map.entry("ia_visor","Leitura do visor"),
        Map.entry("ia_lote","Prévia de lote de CQ"),
        Map.entry("ia_deriva","Deriva de CQ"),
        Map.entry("ia_prioridades","Prioridades"),
        Map.entry("ia_painel","Resumo do painel"),
        Map.entry("ia_auditoria","Resumo da auditoria")
    );

    private final IntelligenceGateway gateway;
    private final PortalCliente portal;
    private final RotinasLabs rotinas;
    private final Qualidade cq;
    private final Assistencia eventos;
    private final JdbcClient db;

    ResumosIA(IntelligenceGateway gateway,PortalCliente portal,RotinasLabs rotinas,Qualidade cq,Assistencia eventos,JdbcClient db) {
        this.gateway=gateway;
        this.portal=portal;
        this.rotinas=rotinas;
        this.cq=cq;
        this.eventos=eventos;
        this.db=db;
    }

    record PedidoPainel(UUID unidade,String area,Integer dias) {}
    record PedidoAuditoria(UUID unidade,String fonte,Integer dias) {}
    record Metrica(String rotulo,long valor) {}
    record RespostaResumo(boolean gerada,LocalDate inicio,LocalDate fim,String escopo,String texto,
                          List<Metrica> indicadores,List<String> fontes) {}
    record Contagem(String chave,long total) {}

    private record ContextoResumo(PortalCliente.Area area,UUID unidade,UUID alvo,String recurso,
                                  LocalDate inicio,LocalDate fim,String escopo,
                                  List<Metrica> indicadores,List<String> fontes,String guia,String prompt) {}

    static final class Canal {
        private final SseEmitter emitter;
        private final AtomicBoolean cancelado;
        private final AtomicBoolean parcial=new AtomicBoolean(false);
        Canal(SseEmitter emitter,AtomicBoolean cancelado) {
            this.emitter=emitter;
            this.cancelado=cancelado;
        }
        boolean cancelado() { return cancelado.get(); }
        boolean parcial() { return parcial.get(); }
        void delta(String texto) {
            if (texto==null || texto.isEmpty() || cancelado.get()) return;
            try {
                emitter.send(SseEmitter.event().name("delta").data(Map.of("texto",texto)));
                parcial.set(true);
            } catch (IOException | IllegalStateException ex) {
                cancelado.set(true);
            }
        }
    }

    static SseEmitter stream(HttpServletResponse res,Map<String,Object> meta,Function<Canal,Map<String,Object>> trabalho) {
        res.setCharacterEncoding("UTF-8");
        res.setHeader("Cache-Control","no-store");
        res.setHeader("X-Accel-Buffering","no");
        var emitter=new SseEmitter(60_000L);
        var cancelado=new AtomicBoolean(false);
        emitter.onCompletion(()->cancelado.set(true));
        emitter.onTimeout(()->{ cancelado.set(true); emitter.complete(); });
        emitter.onError(e->cancelado.set(true));
        Thread.startVirtualThread(()->{
            var canal=new Canal(emitter,cancelado);
            try {
                var inicial=new LinkedHashMap<String,Object>();
                inicial.put("aviso",AVISO);
                inicial.putAll(meta);
                emitter.send(SseEmitter.event().name("meta").data(inicial));
                var fim=trabalho.apply(canal);
                if (!cancelado.get()) {
                    emitter.send(SseEmitter.event().name("done").data(fim));
                    emitter.complete();
                }
            } catch (Falha f) {
                if (!cancelado.get()) {
                    try {
                        emitter.send(SseEmitter.event().name("error")
                            .data(Map.of("erro",f.getMessage(),"parcial",canal.parcial())));
                    } catch (IOException | IllegalStateException ignored) {}
                    emitter.complete();
                }
            } catch (IOException | IllegalStateException ignored) {
                cancelado.set(true);
            } catch (RuntimeException ex) {
                if (!cancelado.get()) {
                    try {
                        emitter.send(SseEmitter.event().name("error")
                            .data(Map.of("erro","Não foi possível concluir o resumo progressivo.","parcial",canal.parcial())));
                    } catch (IOException | IllegalStateException ignored) {}
                    emitter.complete();
                }
            }
        });
        return emitter;
    }

    @PostMapping("/resumo-painel")
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public RespostaResumo resumoPainel(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                       @RequestBody PedidoPainel pedido) {
        var ctx=prepararPainel(conta,vinculo,pedido);
        return executarSincrono(conta,vinculo,ctx);
    }

    @PostMapping(value="/resumo-painel/stream",produces=SSE_UTF8)
    public SseEmitter resumoPainelStream(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                         @RequestBody PedidoPainel pedido,HttpServletResponse res) {
        var ctx=prepararPainel(conta,vinculo,pedido);
        return executarStream(conta,vinculo,ctx,res);
    }

    @PostMapping("/resumo-auditoria")
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public RespostaResumo resumoAuditoria(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                          @RequestBody PedidoAuditoria pedido) {
        var ctx=prepararAuditoria(conta,vinculo,pedido);
        return executarSincrono(conta,vinculo,ctx);
    }

    @PostMapping(value="/resumo-auditoria/stream",produces=SSE_UTF8)
    public SseEmitter resumoAuditoriaStream(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                            @RequestBody PedidoAuditoria pedido,HttpServletResponse res) {
        var ctx=prepararAuditoria(conta,vinculo,pedido);
        return executarStream(conta,vinculo,ctx,res);
    }

    private String remoto(ContextoResumo ctx) {
        return gateway.gerar(ctx.area().contexto().organizacaoId(),ctx.unidade(),ctx.recurso().toUpperCase(Locale.ROOT),
            ctx.prompt(),true);
    }
    private RespostaResumo executarSincrono(PortalCliente.Conta conta,UUID vinculo,ContextoResumo ctx) {
        String texto=ctx.guia();
        boolean gerada=false;
        try {
            texto=remoto(ctx);
            if(texto==null)texto=MotoresIA.gerar(ctx.prompt(),0);
            gerada=true;
        } catch (Falha f) {
            if (f.status!=SERVICE_UNAVAILABLE && f.status!=TOO_MANY_REQUESTS) throw f;
        }
        confirmarERegistrar(conta,vinculo,ctx,gerada);
        return new RespostaResumo(gerada,ctx.inicio(),ctx.fim(),ctx.escopo(),texto,ctx.indicadores(),ctx.fontes());
    }

    private SseEmitter executarStream(PortalCliente.Conta conta,UUID vinculo,ContextoResumo ctx,HttpServletResponse res) {
        Map<String,Object> meta=Map.of(
            "inicio",ctx.inicio(),
            "fim",ctx.fim(),
            "escopo",ctx.escopo(),
            "indicadores",ctx.indicadores(),
            "fontes",ctx.fontes()
        );
        return stream(res,meta,canal->{
            String texto;
            boolean gerada=false;
            try {
                texto=remoto(ctx);
                if(texto==null)texto=MotoresIA.gerarStream(ctx.prompt(),canal::delta,canal::cancelado);
                else MotoresIA.transmitirTexto(texto,canal::delta,canal::cancelado);
                gerada=true;
            } catch (Falha f) {
                if (f.status!=SERVICE_UNAVAILABLE && f.status!=TOO_MANY_REQUESTS) throw f;
                if (canal.parcial()) throw f;
                texto=ctx.guia();
                MotoresIA.transmitirTexto(texto,canal::delta,canal::cancelado);
            }
            if (!canal.cancelado()) confirmarERegistrar(conta,vinculo,ctx,gerada);
            return Map.of(
                "gerada",gerada,
                "inicio",ctx.inicio(),
                "fim",ctx.fim(),
                "escopo",ctx.escopo(),
                "texto",texto,
                "indicadores",ctx.indicadores(),
                "fontes",ctx.fontes()
            );
        });
    }

    private void confirmarERegistrar(PortalCliente.Conta conta,UUID vinculo,ContextoResumo ctx,boolean gerada) {
        var atual=portal.area(conta,vinculo);
        var c=atual.contexto();
        if (!atual.modulosLabs().containsAll(ctx.area().modulosLabs()))
            throw new Falha(FORBIDDEN,"Confira os acessos.");
        if ("resumo_auditoria".equals(ctx.recurso()) && !"administrador".equals(c.papel()))
            throw new Falha(FORBIDDEN,"A auditoria exige acesso administrativo ao Labs.");
        if (ctx.unidade()!=null) rotinas.validarUnidade(rotinas.unidades(c),ctx.unidade());
        eventos.registrar(c,ctx.unidade(),ctx.alvo(),ctx.recurso(),gerada?"gerado":"guia");
    }

    private ContextoResumo prepararPainel(PortalCliente.Conta conta,UUID vinculo,PedidoPainel pedido) {
        exigir(pedido!=null && pedido.unidade()!=null,"Escolha a unidade.");
        int dias=pedido.dias()==null?7:pedido.dias();
        exigir(dias>=1 && dias<=90,"Escolha um período entre 1 e 90 dias.");
        String areaFiltro=pedido.area()==null || pedido.area().isBlank()?null:pedido.area().strip();
        exigir(areaFiltro==null || Qualidade.AREAS.contains(areaFiltro),"Confira a área de CQ.");
        var area=portal.area(conta,vinculo);
        var c=area.contexto();
        var modulos=area.modulosLabs();
        if (modulos.isEmpty()) throw new Falha(FORBIDDEN,"Labs indisponível para este vínculo.");
        var unidades=rotinas.unidades(c);
        rotinas.validarUnidade(unidades,pedido.unidade());
        String nomeUnidade=unidades.stream().filter(u->u.id().equals(pedido.unidade())).findFirst()
            .map(RotinasLabs.Unidade::nome).orElse("Unidade");
        LocalDate hoje=LocalDate.now();
        LocalDate inicio=hoje.minusDays(dias-1);
        UUID org=c.organizacaoId(),unidade=pedido.unidade();
        var indicadores=new ArrayList<Metrica>();
        var fontes=new ArrayList<String>();
        var linhasGuia=new ArrayList<String>();
        fontes.add("Recorte · "+nomeUnidade+" · "+inicio.format(DATA_BR)+" a "+hoje.format(DATA_BR)+" ("+dias+" dias)");
        long alertasAlta=0;
        if (modulos.contains("controle_qualidade") && area.permissoes().contains("consultar_cq")) {
            long medicoes=0,sinalizadas=0,reprovadas=0,posPendentes=0,derivas=0;
            for (var item:cq.seriesZ(conta,vinculo,unidade,areaFiltro,inicio,hoje).entrySet()) {
                var r=item.getKey();
                var serie=item.getValue();
                medicoes+=serie.size();
                for (var x:serie) {
                    if (!x.sinais().isEmpty()) sinalizadas++;
                    if ("REPROVADO".equals(x.status())) reprovadas++;
                    if (x.pendente()) posPendentes++;
                }
                if (r.ativo() && serie.size()>=6 && serie.stream().noneMatch(x->"REPROVADO".equals(x.status()))) {
                    var pontos=serie.subList(Math.max(0,serie.size()-60),serie.size());
                    if (Triagem.detectar(pontos.stream().mapToDouble(Qualidade.Resultado::z).toArray())!=null) derivas++;
                }
            }
            alertasAlta+=reprovadas+posPendentes;
            indicadores.add(new Metrica("Medições CQ",medicoes));
            indicadores.add(new Metrica("Reprovações CQ",reprovadas));
            fontes.add("Controle de qualidade · "+medicoes+" medições, "+sinalizadas+" sinalizadas, "+reprovadas+
                " reprovações, "+posPendentes+" pós-calibrações pendentes e "+derivas+" séries com deriva preventiva.");
            linhasGuia.add(medicoes==0
                ?"CQ · Nenhuma medição registrada no período"+(areaFiltro==null?".":" na área selecionada.")
                :"CQ · "+medicoes+" medições no período ("+reprovadas+" reprovações, "+posPendentes+
                    " pós-calibrações pendentes e "+derivas+" sinais preventivos de deriva).");
            if ("administrador".equals(c.papel())) {
                long pendCQ=db.sql("""
                    SELECT count(*) FROM labs.cq_fila f LEFT JOIN labs.cq_decisao d USING (organizacao_id,unidade_id,origem_id)
                    WHERE f.organizacao_id=? AND f.unidade_id=? AND d.origem_id IS NULL
                    """).params(org,unidade).query(Long.class).single();
                if (pendCQ>0) {
                    fontes.add("Pendências históricas de CQ · "+pendCQ+" aguardando revisão.");
                    linhasGuia.add("Pendências de CQ · "+pendCQ+" registros históricos aguardam conferência administrativa.");
                }
            }
        }
        if (modulos.contains("estoque_reagentes")) {
            long ativos=db.sql("""
                SELECT count(*) FROM labs.registro WHERE organizacao_id=? AND unidade_id=?
                AND rotina='reagentes' AND NOT encerrado AND (saldo>0 OR em_uso>0)
                """).params(org,unidade).query(Long.class).single();
            long vencidos=db.sql("""
                SELECT count(*) FROM labs.registro WHERE organizacao_id=? AND unidade_id=?
                AND rotina='reagentes' AND NOT encerrado AND (saldo>0 OR em_uso>0) AND prazo<?
                """).params(org,unidade,hoje).query(Long.class).single();
            long vencendo=db.sql("""
                SELECT count(*) FROM labs.registro WHERE organizacao_id=? AND unidade_id=?
                AND rotina='reagentes' AND NOT encerrado AND (saldo>0 OR em_uso>0) AND prazo BETWEEN ? AND ?
                """).params(org,unidade,hoje,hoje.plusDays(30)).query(Long.class).single();
            alertasAlta+=vencidos;
            indicadores.add(new Metrica("Reagentes vencidos",vencidos));
            fontes.add("Reagentes · "+ativos+" lotes ativos com saldo, "+vencidos+" vencidos e "+vencendo+" vencem em até 30 dias.");
            linhasGuia.add("Reagentes · "+ativos+" lotes ativos ("+vencidos+" vencidos e "+vencendo+" vencendo em 30 dias).");
        }
        if (modulos.contains("manutencao_temperaturas")) {
            long atrasadas=db.sql("""
                SELECT count(*) FROM labs.registro WHERE organizacao_id=? AND unidade_id=?
                AND rotina='equipamentos' AND NOT encerrado AND NOT manutencao_anulada AND prazo<?
                """).params(org,unidade,hoje).query(Long.class).single();
            long semana=db.sql("""
                SELECT count(*) FROM labs.registro WHERE organizacao_id=? AND unidade_id=?
                AND rotina='equipamentos' AND NOT encerrado AND NOT manutencao_anulada AND prazo BETWEEN ? AND ?
                """).params(org,unidade,hoje,hoje.plusDays(7)).query(Long.class).single();
            long tempMedicoes=db.sql("""
                SELECT count(*) FROM labs.temperatura_medicao WHERE organizacao_id=? AND unidade_id=?
                AND NOT anulada AND data BETWEEN ? AND ?
                """).params(org,unidade,inicio,hoje).query(Long.class).single();
            long tempDesvios=db.sql("""
                SELECT count(*) FROM labs.temperatura_medicao WHERE organizacao_id=? AND unidade_id=?
                AND NOT anulada AND situacao='NAO_CONFORME' AND data BETWEEN ? AND ?
                """).params(org,unidade,inicio,hoje).query(Long.class).single();
            long calVencendo=db.sql("""
                SELECT count(*) FROM labs.temperatura_ponto WHERE organizacao_id=? AND unidade_id=?
                AND ativo AND validade_calibracao IS NOT NULL AND validade_calibracao<=?
                """).params(org,unidade,hoje.plusDays(30)).query(Long.class).single();
            alertasAlta+=atrasadas+tempDesvios;
            indicadores.add(new Metrica("Manutenções atrasadas",atrasadas));
            indicadores.add(new Metrica("Desvios térmicos",tempDesvios));
            fontes.add("Equipamentos · "+atrasadas+" manutenções em atraso e "+semana+" previstas nos próximos 7 dias.");
            fontes.add("Temperatura · "+tempMedicoes+" medições no período, "+tempDesvios+" desvios não conformes e "+
                calVencendo+" calibrações vencendo em 30 dias.");
            linhasGuia.add("Equipamentos e temperatura · "+atrasadas+" manutenções em atraso, "+tempDesvios+
                " desvios térmicos no período e "+calVencendo+" calibrações a vencer.");
        }
        String recomendacao=alertasAlta>0
            ?"Prioridade de revisão · Confira primeiro os itens críticos sinalizados acima antes de liberar rotinas pendentes."
            :"Situação geral · Sem pendências críticas registradas neste período; mantenha a conferência de rotina.";
        linhasGuia.add(recomendacao);
        String guia=String.join("\n",linhasGuia);
        String prompt=montarPrompt("Resuma o painel operacional do laboratório em português brasileiro, em até quatro frases objetivas.",fontes,guia);
        return new ContextoResumo(area,unidade,unidade,"resumo_painel",inicio,hoje,nomeUnidade,indicadores,fontes,guia,prompt);
    }

    private ContextoResumo prepararAuditoria(PortalCliente.Conta conta,UUID vinculo,PedidoAuditoria pedido) {
        exigir(pedido!=null,"Informe os parâmetros do resumo.");
        int dias=pedido.dias()==null?7:pedido.dias();
        exigir(dias>=1 && dias<=90,"Escolha um período entre 1 e 90 dias.");
        String fonteFiltro=Qualidade.texto(pedido.fonte(),40,false);
        var area=portal.area(conta,vinculo);
        var c=area.contexto();
        if (!"administrador".equals(c.papel()) || area.modulosLabs().isEmpty())
            throw new Falha(FORBIDDEN,"A auditoria exige acesso administrativo ao Labs.");
        var unidades=rotinas.unidades(c);
        if (pedido.unidade()!=null) rotinas.validarUnidade(unidades,pedido.unidade());
        boolean global=c.unidadeId()==null;
        var permitidos=new ArrayList<>(area.modulosLabs());
        permitidos.add("geral");
        if (global && pedido.unidade()==null) permitidos.add("organizacao");
        var ids=unidades.stream().map(RotinasLabs.Unidade::id)
            .filter(id->pedido.unidade()==null || pedido.unidade().equals(id)).toList();
        LocalDate hoje=LocalDate.now();
        LocalDate inicio=hoje.minusDays(dias-1);
        var filtroIds=ids.isEmpty()?Collections.singletonList(null):ids;
        String baseWhere="""
            WHERE organizacao_id=:org AND modulo IN (:modulos)
              AND (unidade_id IS NULL OR unidade_id IN (:ids))
              AND (:fonte='' OR fonte=:fonte)
              AND instante >= CAST(:inicio AS date)::timestamp AT TIME ZONE 'America/Sao_Paulo'
              AND instante < (CAST(:fim AS date)+1)::timestamp AT TIME ZONE 'America/Sao_Paulo'
            """;
        long total=db.sql("SELECT count(*) FROM labs.auditoria "+baseWhere)
            .param("org",c.organizacaoId()).param("modulos",permitidos).param("ids",filtroIds)
            .param("fonte",fonteFiltro).param("inicio",inicio).param("fim",hoje).query(Long.class).single();
        long criticas=db.sql("SELECT count(*) FROM labs.auditoria "+baseWhere+
                " AND acao IN ('anular','cancelar','arquivar','estorno','reabrir','suspender')")
            .param("org",c.organizacaoId()).param("modulos",permitidos).param("ids",filtroIds)
            .param("fonte",fonteFiltro).param("inicio",inicio).param("fim",hoje).query(Long.class).single();
        var porFonte=db.sql("SELECT fonte chave,count(*) total FROM labs.auditoria "+baseWhere+
                " GROUP BY fonte ORDER BY total DESC,fonte LIMIT 6")
            .param("org",c.organizacaoId()).param("modulos",permitidos).param("ids",filtroIds)
            .param("fonte",fonteFiltro).param("inicio",inicio).param("fim",hoje).query(Contagem.class).list();
        var porAutor=db.sql("SELECT autor chave,count(*) total FROM labs.auditoria "+baseWhere+
                " GROUP BY autor ORDER BY total DESC,autor LIMIT 5")
            .param("org",c.organizacaoId()).param("modulos",permitidos).param("ids",filtroIds)
            .param("fonte",fonteFiltro).param("inicio",inicio).param("fim",hoje).query(Contagem.class).list();
        String escopo=pedido.unidade()!=null
            ?unidades.stream().filter(u->u.id().equals(pedido.unidade())).findFirst().map(RotinasLabs.Unidade::nome).orElse("Unidade")
            :(global?"Toda a organização":"Unidades permitidas");
        var indicadores=List.of(
            new Metrica("Eventos",total),
            new Metrica("Origens ativas",porFonte.size()),
            new Metrica("Ações críticas",criticas)
        );
        var fontes=new ArrayList<String>();
        fontes.add("Escopo · "+escopo+" · "+inicio.format(DATA_BR)+" a "+hoje.format(DATA_BR)+" ("+dias+" dias)");
        fontes.add("Volume · "+total+" eventos registrados, sendo "+criticas+" ações críticas (anulação, cancelamento, arquivamento, estorno ou suspensão).");
        if (!porFonte.isEmpty()) {
            fontes.add("Principais origens · "+porFonte.stream()
                .map(x->FONTES.getOrDefault(x.chave(),x.chave())+" ("+x.total()+")").reduce((a,b)->a+", "+b).orElse(""));
        }
        if (!porAutor.isEmpty()) {
            fontes.add("Autores com mais registros · "+porAutor.stream()
                .map(x->x.chave()+" ("+x.total()+")").reduce((a,b)->a+", "+b).orElse(""));
        }
        var linhasGuia=new ArrayList<String>();
        if (total==0) {
            linhasGuia.add("Auditoria · Nenhum evento encontrado no período e nos filtros informados.");
        } else {
            linhasGuia.add("Auditoria · Foram registrados "+total+" eventos em "+porFonte.size()+
                (porFonte.size()==1?" origem":" origens")+" no período analisado.");
            if (!porFonte.isEmpty()) {
                var principal=porFonte.getFirst();
                linhasGuia.add("Maior concentração · "+FONTES.getOrDefault(principal.chave(),principal.chave())+
                    " com "+principal.total()+(principal.total()==1?" registro.":" registros."));
            }
            linhasGuia.add(criticas>0
                ?"Atenção · Há "+criticas+" ações críticas (anulação, cancelamento, arquivamento, estorno ou suspensão) para revisão administrativa."
                :"Integridade · Nenhuma anulação, cancelamento, arquivamento ou estorno registrado neste recorte.");
        }
        String guia=String.join("\n",linhasGuia);
        String prompt=montarPrompt("Resuma a trilha de auditoria administrativa em português brasileiro, em até quatro frases objetivas.",fontes,guia);
        UUID alvo=pedido.unidade()!=null?pedido.unidade():c.organizacaoId();
        return new ContextoResumo(area,pedido.unidade(),alvo,"resumo_auditoria",inicio,hoje,escopo,indicadores,fontes,guia,prompt);
    }

    static String montarPrompt(String instrucao,List<String> fontes,String guia) {
        var sb=new StringBuilder("""
            <|im_start|>system
            Você é o assistente do software Hexxon Labs.
            """).append(instrucao).append('\n')
            .append("Use exclusivamente os números e fatos abaixo. Não invente causas, não dê orientação clínica nem autorize liberações.\n");
        for (String linha:fontes) sb.append(Conversa.trecho(linha,500)).append('\n');
        sb.append("<|im_end|>\n<|im_start|>user\nApresente o resumo executivo deste período com foco em revisão técnica. /no_think<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n");
        return sb.toString();
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> falha(Falha f) {
        return ResponseEntity.status(f.status).contentType(MediaType.APPLICATION_JSON).body(Map.of("erro",f.getMessage()));
    }
}
