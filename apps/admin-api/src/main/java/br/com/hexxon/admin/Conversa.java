package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import jakarta.servlet.http.HttpServletResponse;
import java.util.*;
import java.time.LocalDate;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import static org.springframework.http.HttpStatus.*;
import static br.com.hexxon.admin.Qualidade.exigir;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/assistente")
class Conversa {
    private final IntelligenceGateway gateway;
    private final PortalCliente portal;
    private final RotinasLabs rotinas;
    private final Assistencia eventos;
    private final InvestigacaoCQ investigacao;
    private final JdbcClient db;

    Conversa(IntelligenceGateway gateway,PortalCliente portal,RotinasLabs rotinas,Assistencia eventos,InvestigacaoCQ investigacao,JdbcClient db) {
        this.gateway=gateway;
        this.portal=portal;
        this.rotinas=rotinas;
        this.eventos=eventos;
        this.investigacao=investigacao;
        this.db=db;
    }

    record Audio(UUID unidade,byte[] pcm) {}
    record Turno(String pergunta,String resposta) {}
    record Pedido(UUID unidade,String pergunta,List<Turno> historico,InvestigacaoCQ.Pedido caso) {}
    record Resposta(boolean gerada,String texto,List<String> fontes) {}
    private record ContextoChat(PortalCliente.Area area,UUID unidade,Pedido pedido,
                                List<String> fontes,List<String> guia,String prompt) {}

    private PortalCliente.Area acesso(PortalCliente.Conta conta,UUID vinculo) {
        var area=portal.area(conta,vinculo);
        if (area.modulosLabs().isEmpty()) throw new Falha(FORBIDDEN,"Labs indisponível para este vínculo.");
        return area;
    }

    @GetMapping("/unidades")
    public List<RotinasLabs.Unidade> unidades(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo) {
        return rotinas.unidades(acesso(conta,vinculo).contexto());
    }

    @PostMapping("/voz")
    public Map<String,String> voz(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                 @RequestBody Audio audio) {
        var c=acesso(conta,vinculo).contexto();
        rotinas.validarUnidade(rotinas.unidades(c),audio.unidade());
        var texto=MotoresIA.transcrever(audio.pcm());
        eventos.registrar(c,audio.unidade(),audio.unidade(),"voz",texto.isBlank()?"sem_leitura":"transcrito");
        return Map.of("texto",texto);
    }

    @PostMapping("/causas")
    public InvestigacaoCQ.Caso causas(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                      @RequestBody InvestigacaoCQ.Pedido pedido) {
        exigir(pedido!=null && pedido.serie()!=null,"Escolha a série.");
        var unidade=pedido.serie().unidade();
        var c=rotinas.qualidade(conta,vinculo,unidade);
        var caso=investigacao.investigar(conta,vinculo,unidade,pedido);
        eventos.registrar(c,unidade,pedido.medicao(),"causas","investigacao");
        return caso;
    }

    @PostMapping(value="/causas/stream",produces=ResumosIA.SSE_UTF8)
    public SseEmitter causasStream(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                   @RequestBody InvestigacaoCQ.Pedido pedido,HttpServletResponse res) {
        exigir(pedido!=null && pedido.serie()!=null,"Escolha a série.");
        var unidade=pedido.serie().unidade();
        var c=rotinas.qualidade(conta,vinculo,unidade);
        var caso=investigacao.investigar(conta,vinculo,unidade,pedido);
        String sintese=resumirCaso(caso);
        return ResumosIA.stream(res,Map.of("caso",caso),canal->{
            MotoresIA.transmitirTexto(sintese,canal::delta,canal::cancelado);
            if (!canal.cancelado()) {
                rotinas.qualidade(conta,vinculo,unidade);
                eventos.registrar(c,unidade,pedido.medicao(),"causas","investigacao");
            }
            return Map.of("gerada",false,"texto",sintese,"caso",caso);
        });
    }

    static String resumirCaso(InvestigacaoCQ.Caso caso) {
        var linhas=new ArrayList<String>();
        linhas.add("Revisão "+caso.revisao()+" · Sinais registrados: "+String.join(", ",caso.sinais())+".");
        for (var e:caso.evidencias()) {
            linhas.add(e.origem()+" · "+e.registro()+" Conferir com a equipe: "+e.pergunta());
        }
        return String.join("\n",linhas);
    }

    static String trecho(String s,int limite) {
        exigir(s!=null && !s.isBlank() && s.length()<=limite,"Confira o tamanho da mensagem.");
        return s.replaceAll("[\\p{Cntrl}<>|]"," ").strip();
    }

    static Set<String> assuntos(String pergunta) {
        String t=java.text.Normalizer.normalize(pergunta.toLowerCase(Locale.ROOT),java.text.Normalizer.Form.NFD)
            .replaceAll("\\p{M}","");
        var origens=new LinkedHashSet<String>();
        if (t.matches(".*(lote|reagente|frasco).*")) origens.add("Reagente");
        if (t.matches(".*(equipamento|patrimonio|manutenc|calibr).*")) origens.add("Equipamento");
        if (t.contains("calibr")) origens.add("Pós-calibração");
        if (t.matches(".*(temperatura|termic|armazenamento|umidade).*")) origens.add("Temperatura");
        if (t.matches(".*(historico|recorrencia|repeti|rodada).*")) origens.add("Histórico da referência");
        return origens;
    }

    private ContextoChat prepararChat(PortalCliente.Conta conta,UUID vinculo,Pedido pedido) {
        exigir(pedido!=null,"Envie uma mensagem.");
        var area=acesso(conta,vinculo);
        var c=area.contexto();
        var unidade=pedido.unidade();
        rotinas.validarUnidade(rotinas.unidades(c),unidade);
        String pergunta=trecho(pedido.pergunta(),400);
        exigir(pedido.historico()!=null && pedido.historico().size()<=2,"Abra uma nova conversa.");
        var fontes=new ArrayList<String>();
        var guia=new ArrayList<String>();
        if (pedido.caso()!=null) {
            var caso=investigacao.investigar(conta,vinculo,unidade,pedido.caso());
            var foco=assuntos(pergunta);
            fontes.add("Medição de "+caso.data().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))+
                " · "+String.join(", ",caso.sinais()));
            for (var e:caso.evidencias()) {
                if (!foco.isEmpty() && !foco.contains(e.origem())) continue;
                fontes.add(e.origem()+" · "+e.registro());
                guia.add(e.pergunta());
            }
            if (guia.isEmpty()) guia.add("Não há evidência disponível sobre esse assunto no recorte autorizado.");
        } else {
            var org=c.organizacaoId();
            LocalDate hoje=LocalDate.now();
            if (area.modulosLabs().contains("controle_qualidade")) {
                long total=db.sql("""
                    SELECT count(*) FROM (SELECT DISTINCT ON (l.id) l.anulada,l.data
                    FROM labs.cq_leitura l JOIN labs.cq_referencia r ON r.id=l.referencia
                    WHERE r.organizacao_id=? AND r.unidade_id=? ORDER BY l.id,l.revisao DESC) a
                    WHERE NOT anulada AND data BETWEEN ? AND ?
                    """).params(org,unidade,hoje.withDayOfMonth(1),hoje).query(Long.class).single();
                fontes.add("Medições de CQ no mês até hoje · "+total);
                guia.add("Em Controle de qualidade, selecione a referência, clique em Analisar série e investigue um sinal em Investigar causas.");
            }
            if (area.modulosLabs().contains("estoque_reagentes")) {
                fontes.add("Lotes ativos vencidos · "+db.sql("""
                    SELECT count(*) FROM labs.registro WHERE organizacao_id=? AND unidade_id=?
                    AND rotina='reagentes' AND NOT encerrado AND prazo<?
                    """).params(org,unidade,hoje).query(Long.class).single());
                guia.add("Em Reagentes, confira a validade e a movimentação do lote.");
            }
            if (area.modulosLabs().contains("manutencao_temperaturas")) {
                fontes.add("Manutenções em atraso · "+db.sql("""
                    SELECT count(*) FROM labs.registro WHERE organizacao_id=? AND unidade_id=?
                    AND rotina='equipamentos' AND NOT encerrado AND prazo<?
                    """).params(org,unidade,hoje).query(Long.class).single());
                fontes.add("Desvios de temperatura no mês até hoje · "+db.sql("""
                    SELECT count(*) FROM labs.temperatura_medicao WHERE organizacao_id=? AND unidade_id=?
                    AND NOT anulada AND situacao='NAO_CONFORME' AND data BETWEEN ? AND ?
                    """).params(org,unidade,hoje.withDayOfMonth(1),hoje).query(Long.class).single());
                guia.add("Em Temperatura, clique em Registrar medição, escolha o ponto, digite mínima e máxima ou use Ler fotos do visor. Confira antes de salvar. Em Equipamentos, consulte a agenda.");
            }
            if(area.modulosLabs().contains("recepcao_resultados")){
                fontes.add("Marcações pendentes na Recepção · "+db.sql("""
                    SELECT count(*) FROM labs.recepcao_marcacao WHERE organizacao_id=? AND unidade_id=?
                    AND status IN ('PENDENTE','AGUARDANDO_COMPLEMENTO','EM_DIGITACAO')
                    """).params(org,unidade).query(Long.class).single());
                fontes.add("Conversas aguardando atendimento humano · "+db.sql("""
                    SELECT count(*) FROM labs.recepcao_conversa WHERE organizacao_id=? AND unidade_id=?
                    AND modo='AGUARDANDO_HUMANO'
                    """).params(org,unidade).query(Long.class).single());
            }
            if(area.modulosLabs().contains("estoque_reagentes")){
                fontes.add("Lotes ativos com vencimento nos próximos 30 dias · "+db.sql("""
                    SELECT count(*) FROM labs.registro WHERE organizacao_id=? AND unidade_id=?
                    AND rotina='reagentes' AND NOT encerrado AND prazo BETWEEN ? AND ?
                    """).params(org,unidade,hoje,hoje.plusDays(30)).query(Long.class).single());
                if(pergunta.toLowerCase(Locale.ROOT).matches(".*(estoque|lote|frasco|reagente|venc|saldo|priori).*"))
                    detalhes(org,unidade,"reagentes",fontes);
            }
            if(area.modulosLabs().contains("manutencao_temperaturas")&&
                pergunta.toLowerCase(Locale.ROOT).matches(".*(agenda|equipamento|prazo|manuten|priori|patrim).*"))
                detalhes(org,unidade,"equipamentos",fontes);
            guia.add("No Assistente, clique em Falar e diga Abrir seguido do nome de uma tela. Clique em Parar, confira o texto e confirme em Abrir tela.");
        }
        var prompt=new StringBuilder("""
            <|im_start|>system
            Você é o assistente do software Hexxon Labs. Responda em português brasileiro, em até três frases.
            Use apenas os dados e o guia abaixo. Se faltar informação, diga o que falta.
            Não execute ações. Não dê orientação clínica, não autorize liberações nem afirme causas.
            """);
        if (pedido.caso()!=null) {
            prompt.append("Escolha a fonte mais relevante para a pergunta. Responda somente com o número da fonte.\n")
                .append(fontes.getFirst()).append('\n');
            for(int i=1;i<fontes.size();i++)
                prompt.append(i).append(". ").append(trecho(fontes.get(i),500)).append(" ").append(guia.get(i-1)).append('\n');
        } else {
            for(String linha:fontes) prompt.append(trecho(linha,500)).append('\n');
            prompt.append(String.join("\n",guia));
        }
        prompt.append("<|im_end|>\n");
        for (var t:pedido.historico()) {
            exigir(t!=null,"Turno inválido.");
            String anterior=trecho(t.pergunta(),400),resposta=trecho(t.resposta(),600);
            // Uma nova pergunta sobre uma única fonte não deve herdar hipóteses de outras origens.
            if (pedido.caso()!=null && fontes.size()==2) continue;
            prompt.append("<|im_start|>user\n").append(anterior).append("<|im_end|>\n<|im_start|>assistant\n")
                .append(resposta).append("<|im_end|>\n");
        }
        prompt.append("<|im_start|>user\n").append(pergunta).append(" /no_think<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n");
        return new ContextoChat(area,unidade,pedido,fontes,guia,prompt.toString());
    }

    private void detalhes(UUID org,UUID unidade,String rotina,List<String> fontes){
        var itens=db.sql("""
            SELECT left(nome,100),left(codigo,50),prazo,saldo,em_uso,count(*) over() total FROM labs.registro
            WHERE organizacao_id=? AND unidade_id=? AND rotina=? AND NOT encerrado ORDER BY prazo,id LIMIT 8
            """).params(org,unidade,rotina).query((r,i)->rotina+" · "+r.getString(1)+" · "+r.getString(2)+
                " · prazo "+r.getDate(3)+(rotina.equals("reagentes")?" · saldo "+r.getInt(4)+" · em uso "+r.getInt(5):"")+
                " · item "+(i+1)+" de "+r.getInt(6)).list();
        if(!itens.isEmpty()){
            fontes.add("Primeiros "+itens.size()+" itens por prazo · "+rotina);
            fontes.addAll(itens);
        }
    }

    private String remoto(ContextoChat ctx){
        boolean caso=ctx.pedido().caso()!=null;
        String pergunta=ctx.pedido().pergunta().toLowerCase(Locale.ROOT);
        boolean complexa=caso||pergunta.matches(".*(compar|tendên|investig|causa|planej|priori|anal[ií]|relat[oó]rio).*");
        return gateway.gerar(ctx.area().contexto().organizacaoId(),ctx.unidade(),caso?"CAUSAS":"CHAT",
            ctx.prompt().replaceAll("<\\|[^>]+>"," ").replace("/no_think",""),complexa);
    }

    private String fallbackChat(ContextoChat ctx) {
        String texto=String.join("\n",ctx.guia());
        if (ctx.pedido().caso()!=null && ctx.fontes().size()==2) texto=ctx.fontes().getLast()+"\n"+texto;
        return texto;
    }

    private void registrarChat(PortalCliente.Conta conta,UUID vinculo,ContextoChat ctx,boolean gerada) {
        var atual=acesso(conta,vinculo);
        if (!atual.modulosLabs().containsAll(ctx.area().modulosLabs())) throw new Falha(FORBIDDEN,"Confira os acessos.");
        rotinas.validarUnidade(rotinas.unidades(atual.contexto()),ctx.unidade());
        eventos.registrar(ctx.area().contexto(),ctx.unidade(),
            ctx.pedido().caso()==null?ctx.unidade():ctx.pedido().caso().medicao(),"chat",gerada?"gerado":"guia");
    }

    @PostMapping("/chat")
    public Resposta conversar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                              @RequestBody Pedido pedido) {
        var ctx=prepararChat(conta,vinculo,pedido);
        String texto;
        boolean gerada=false;
        try {
            if (pedido.caso()!=null && ctx.fontes().size()==1) throw new Falha(SERVICE_UNAVAILABLE,"Sem evidências.");
            if (pedido.caso()!=null) {
                String escolha=remoto(ctx);
                if(escolha==null)escolha=MotoresIA.gerar(ctx.prompt(),ctx.fontes().size()-1);
                texto=orientar(escolha,ctx.fontes(),ctx.guia());
            } else {
                texto=remoto(ctx);
                if(texto==null)texto=MotoresIA.gerar(ctx.prompt(),0);
            }
            gerada=true;
        } catch (Falha f) {
            if (f.status!=SERVICE_UNAVAILABLE && f.status!=TOO_MANY_REQUESTS) throw f;
            texto=fallbackChat(ctx);
        }
        registrarChat(conta,vinculo,ctx,gerada);
        return new Resposta(gerada,texto,ctx.fontes());
    }

    @PostMapping(value="/chat/stream",produces=ResumosIA.SSE_UTF8)
    public SseEmitter conversarStream(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                      @RequestBody Pedido pedido,HttpServletResponse res) {
        var ctx=prepararChat(conta,vinculo,pedido);
        return ResumosIA.stream(res,Map.of("fontes",ctx.fontes()),canal->{
            String texto;
            boolean gerada=false;
            try {
                if (pedido.caso()!=null && ctx.fontes().size()==1) throw new Falha(SERVICE_UNAVAILABLE,"Sem evidências.");
                if (pedido.caso()!=null) {
                    String escolha=remoto(ctx);
                    if(escolha==null)escolha=MotoresIA.gerar(ctx.prompt(),ctx.fontes().size()-1);
                    texto=orientar(escolha,ctx.fontes(),ctx.guia());
                    gerada=true;
                    MotoresIA.transmitirTexto(texto,canal::delta,canal::cancelado);
                } else {
                    texto=remoto(ctx);
                    if(texto==null)texto=MotoresIA.gerarStream(ctx.prompt(),canal::delta,canal::cancelado);
                    else MotoresIA.transmitirTexto(texto,canal::delta,canal::cancelado);
                    gerada=true;
                }
            } catch (Falha f) {
                if (f.status!=SERVICE_UNAVAILABLE && f.status!=TOO_MANY_REQUESTS) throw f;
                if (canal.parcial()) throw f;
                texto=fallbackChat(ctx);
                MotoresIA.transmitirTexto(texto,canal::delta,canal::cancelado);
            }
            if (!canal.cancelado()) registrarChat(conta,vinculo,ctx,gerada);
            return Map.of("gerada",gerada,"texto",texto,"fontes",ctx.fontes());
        });
    }

    static String orientar(String escolha,List<String> fontes,List<String> guia) {
        if (!escolha.matches("[1-9]") || Integer.parseInt(escolha)>guia.size())
            throw new Falha(SERVICE_UNAVAILABLE,"Seleção inválida.");
        int i=Integer.parseInt(escolha);
        return fontes.get(i)+"\n\nPara investigar · "+guia.get(i-1);
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> falha(Falha f) {
        return ResponseEntity.status(f.status).contentType(MediaType.APPLICATION_JSON).body(Map.of("erro",f.getMessage()));
    }
}
