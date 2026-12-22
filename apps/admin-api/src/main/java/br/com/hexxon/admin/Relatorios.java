package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import br.com.hexxon.admin.PortalCliente.Conta;
import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import static br.com.hexxon.admin.RotinasLabs.texto;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/relatorios")
class Relatorios {
    private static final DateTimeFormatter DATA=DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DATA_HORA=DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
        .withZone(ZoneId.systemDefault());
    private static final Set<String> ETIQUETAS=Set.of("Sem etiqueta","Rascunho","Revisão interna","Mensal","Auditoria");
    private static final String DECLARACAO="Conferi integralmente este relatório e confirmo minha assinatura eletrônica interna.";

    private final PortalCliente portal;
    private final RotinasLabs rotinas;
    private final JdbcClient db;
    private final PasswordEncoder encoder;
    private final Institucional institucional;
    private final Map<UUID,Deque<Instant>> tentativas=new HashMap<>();

    Relatorios(PortalCliente portal,RotinasLabs rotinas,JdbcClient db,PasswordEncoder encoder,Institucional institucional) {
        this.portal=portal;
        this.rotinas=rotinas;
        this.db=db;
        this.encoder=encoder;
        this.institucional=institucional;
    }

    record Modelo(String codigo,String titulo,String descricao,String categoria) {}
    record Evento(UUID relatorioId,int revisao,String acao,String detalhe,String registroProfissional,
                  String nome,String autor,String papel,String resumo,OffsetDateTime criadoEm) {}
    record Documento(UUID id,String modelo,String titulo,LocalDate inicio,LocalDate fim,String etiqueta,
                     String estado,int revisao,String autor,String resumo,OffsetDateTime criadoEm,
                     List<Evento> eventos) {}
    record Painel(List<RotinasLabs.Unidade> unidades,UUID unidade,LocalDate hoje,List<Modelo> modelos,
                  List<Documento> documentos,boolean podeAssinar,boolean podeCancelar,String declaracao) {}
    record PedidoGeracao(UUID unidade,String modelo,LocalDate inicio,LocalDate fim,String etiqueta,
                         String area,String equipamento) {}
    record PedidoAcao(UUID unidade,UUID id,int revisao,String resumo,String acao,String detalhe,
                      String registroProfissional,boolean confirmar,String senha) {
        @Override public String toString() { return "Ação em relatório V2"; }
    }
    record Verificacao(boolean encontrado,boolean integro,UUID id,String titulo,String modelo,
                       String estado,String etiqueta,LocalDate inicio,LocalDate fim,
                       String autor,OffsetDateTime criadoEm,String assinante,
                       String registroProfissional,OffsetDateTime assinadoEm) {}

    private static void exigir(boolean ok,String msg) {
        if (!ok) throw new Falha(BAD_REQUEST,msg);
    }

    private PortalCliente.Area areaAutorizada(Conta conta,UUID vinculo) {
        var area=portal.area(conta,vinculo);
        boolean ok=area.labsDisponivel() && area.modulosLabs().stream()
            .anyMatch(GestaoEmpresaService.MODULOS_PADRAO::contains);
        if (!ok) throw new Falha(FORBIDDEN,"Relatórios indisponíveis para este vínculo.");
        return area;
    }

    private List<Modelo> modelosDisponiveis(List<String> modulos) {
        var lista=new ArrayList<Modelo>();
        lista.add(new Modelo("consolidado","Consolidado Multissetor",
            "Resumo integrado de todas as rotinas habilitadas na unidade no período.","Gestão"));
        if (modulos.contains("controle_qualidade")) {
            lista.add(new Modelo("cq_operacional","Operacional de Controle de Qualidade",
                "Estatísticas por referência (média, DP, CV%, conformidade), medições e filtro por área/equipamento.","Qualidade"));
            lista.add(new Modelo("westgard_pos","Westgard e Pré/Pós-Calibração",
                "Sinais de Westgard, pós-calibrações pendentes e resoluções com CV.","Qualidade"));
        }
        if (modulos.contains("estoque_reagentes"))
            lista.add(new Modelo("reagentes_rastreabilidade","Estoque e Rastreabilidade de Reagentes",
                "Saldos fechados e em uso, alertas de validade, pendências e vínculos com CQ.","Estoque"));
        if (modulos.contains("manutencao_temperaturas")) {
            lista.add(new Modelo("temperatura_consolidado","Controle Térmico Consolidado",
                "Pontos, calibrações, conformidade, leituras e não conformidades com ação corretiva.","Temperatura"));
            lista.add(new Modelo("manutencao_indicadores","Indicadores de Equipamentos e Manutenção",
                "Agenda de manutenções, atrasos, realizações e histórico por patrimônio.","Manutenção"));
        }
        lista.add(new Modelo("pacote_regulatorio","Pacote Regulatório (RDC 978/2025)",
            "Dossiê completo para auditoria com indicadores, conformidade térmica, CQ, estoque e manutenção.","Regulatório"));
        return lista;
    }

    private UUID resolverUnidade(PortalCliente.Contexto c,UUID unidade) {
        var unidades=rotinas.unidades(c);
        if (unidade==null && !unidades.isEmpty()) unidade=unidades.get(0).id();
        rotinas.validarUnidade(unidades,unidade);
        return unidade;
    }

    private String nomeUnidade(PortalCliente.Contexto c,UUID unidade) {
        return rotinas.unidades(c).stream().filter(u->u.id().equals(unidade))
            .map(RotinasLabs.Unidade::nome).findFirst().orElse("");
    }

    private static String sha256(byte[] dados) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(dados));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private synchronized void limitar(UUID pessoa) {
        var agora=Instant.now();
        tentativas.values().removeIf(fila->{
            while (!fila.isEmpty() && fila.peekFirst().isBefore(agora.minusSeconds(60))) fila.removeFirst();
            return fila.isEmpty();
        });
        var fila=tentativas.computeIfAbsent(pessoa,k->new ArrayDeque<>());
        if (fila.size()>=5) throw new Falha(TOO_MANY_REQUESTS,"Aguarde um minuto antes de confirmar novamente.");
        fila.addLast(agora);
    }

    private List<Documento> carregarDocumentos(UUID org,UUID unidade) {
        record Row(UUID id,String modelo,String titulo,LocalDate inicio,LocalDate fim,String etiqueta,
                   String estado,int revisao,String autor,String resumo,OffsetDateTime criadoEm) {}
        var rows=db.sql("""
            SELECT id,modelo,titulo,inicio,fim,etiqueta,estado,revisao,autor,resumo,criado_em
            FROM labs.relatorio_v2
            WHERE organizacao_id=? AND unidade_id=?
            ORDER BY criado_em DESC
            """).params(org,unidade).query(Row.class).list();
        var mapa=new HashMap<UUID,List<Evento>>();
        db.sql("""
            SELECT e.relatorio_id,e.revisao,e.acao,e.detalhe,e.registro_profissional,
                   e.nome,e.autor,e.papel,e.resumo,e.criado_em
            FROM labs.relatorio_v2_evento e JOIN labs.relatorio_v2 r ON r.id=e.relatorio_id
            WHERE r.organizacao_id=? AND r.unidade_id=?
            ORDER BY e.revisao
            """).params(org,unidade).query(Evento.class).list()
            .forEach(e->mapa.computeIfAbsent(e.relatorioId(),k->new ArrayList<>()).add(e));
        return rows.stream().map(r->new Documento(r.id(),r.modelo(),r.titulo(),r.inicio(),r.fim(),
            r.etiqueta(),r.estado(),r.revisao(),r.autor(),r.resumo(),r.criadoEm(),
            mapa.getOrDefault(r.id(),List.of()))).toList();
    }

    @GetMapping("/painel")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Painel painel(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                         @RequestParam(required=false) UUID unidade) {
        var area=areaAutorizada(conta,vinculo);
        var c=area.contexto();
        var unidades=rotinas.unidades(c);
        UUID u=resolverUnidade(c,unidade);
        boolean assinar="administrador".equals(c.papel())
            || area.permissoes().contains("conferir_liberar_resultados");
        boolean cancelar="administrador".equals(c.papel());
        return new Painel(unidades,u,LocalDate.now(),modelosDisponiveis(area.modulosLabs()),
            carregarDocumentos(c.organizacaoId(),u),assinar,cancelar,DECLARACAO);
    }

    private Modelo validarModelo(List<String> modulos,String codigo) {
        return modelosDisponiveis(modulos).stream().filter(m->m.codigo().equals(codigo)).findFirst()
            .orElseThrow(()->new Falha(BAD_REQUEST,"Modelo de relatório indisponível para este vínculo."));
    }

    private void validarPeriodo(LocalDate inicio,LocalDate fim) {
        exigir(inicio!=null && fim!=null && inicio.getYear()>=1900 && fim.getYear()<=9999 && !fim.isBefore(inicio),
            "Informe um período válido (data inicial até data final).");
    }

    @GetMapping("/sugestoes-equipamentos")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,List<String>> sugestoesEquipamentos(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                                                          @RequestParam(required=false) UUID unidade) {
        var area=areaAutorizada(conta,vinculo);
        var c=area.contexto();
        UUID u=resolverUnidade(c,unidade);
        var nomes=new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        if (area.modulosLabs().contains("controle_qualidade")) {
            nomes.addAll(db.sql("""
                SELECT DISTINCT btrim(equipamento) FROM labs.cq_referencia
                WHERE organizacao_id=? AND unidade_id=? AND btrim(coalesce(equipamento,''))<>''
                """).params(c.organizacaoId(),u).query(String.class).list());
        }
        if (area.modulosLabs().contains("manutencao_temperaturas")) {
            nomes.addAll(db.sql("""
                SELECT DISTINCT btrim(nome) FROM labs.registro
                WHERE organizacao_id=? AND unidade_id=? AND rotina='equipamentos'
                  AND NOT manutencao_anulada AND btrim(coalesce(nome,''))<>''
                """).params(c.organizacaoId(),u).query(String.class).list());
            nomes.addAll(db.sql("""
                SELECT DISTINCT btrim(codigo) FROM labs.registro
                WHERE organizacao_id=? AND unidade_id=? AND rotina='equipamentos'
                  AND NOT manutencao_anulada AND btrim(coalesce(codigo,''))<>''
                """).params(c.organizacaoId(),u).query(String.class).list());
            nomes.addAll(db.sql("""
                SELECT DISTINCT btrim(nome) FROM labs.temperatura_ponto
                WHERE organizacao_id=? AND unidade_id=? AND ativo AND btrim(coalesce(nome,''))<>''
                """).params(c.organizacaoId(),u).query(String.class).list());
            nomes.addAll(db.sql("""
                SELECT DISTINCT btrim(nome) FROM labs.interfaceamento_maquina
                WHERE organizacao_id=? AND unidade_id=? AND ativo AND btrim(coalesce(nome,''))<>''
                """).params(c.organizacaoId(),u).query(String.class).list());
        }
        return Map.of("equipamentos",List.copyOf(nomes));
    }

    private String normalizarArea(String area) {
        if (area==null || area.isBlank()) return null;
        String limpa=area.strip().toLowerCase(Locale.ROOT);
        exigir(Qualidade.AREAS.contains(limpa),"Área de CQ inválida.");
        return limpa;
    }

    private String normalizarEquipamento(String equipamento) {
        if (equipamento==null || equipamento.isBlank()) return null;
        return texto(equipamento,120);
    }

    @PostMapping("/previa")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<byte[]> previa(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                                         @RequestBody PedidoGeracao p) {
        var area=areaAutorizada(conta,vinculo);
        var c=area.contexto();
        UUID u=resolverUnidade(c,p.unidade());
        var modelo=validarModelo(area.modulosLabs(),p.modelo());
        validarPeriodo(p.inicio(),p.fim());
        String filtroArea=normalizarArea(p.area());
        String filtroEquip=normalizarEquipamento(p.equipamento());
        byte[] pdf=montarPdf(c,area.modulosLabs(),u,nomeUnidade(c,u),modelo,p.inicio(),p.fim(),
            filtroArea,filtroEquip,conta.getUsername(),null,true);
        return ResponseEntity.ok()
            .header("Content-Type","application/pdf")
            .header("Cache-Control","no-store")
            .body(pdf);
    }

    @PostMapping("/emitir")
    @Transactional
    public ResponseEntity<Map<String,Object>> emitir(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                                                     @RequestBody PedidoGeracao p) {
        var area=areaAutorizada(conta,vinculo);
        var c=area.contexto();
        UUID u=resolverUnidade(c,p.unidade());
        var modelo=validarModelo(area.modulosLabs(),p.modelo());
        validarPeriodo(p.inicio(),p.fim());
        String filtroArea=normalizarArea(p.area());
        String filtroEquip=normalizarEquipamento(p.equipamento());
        String etiqueta=p.etiqueta()==null || p.etiqueta().isBlank() ? "Sem etiqueta" : texto(p.etiqueta(),40);
        exigir(ETIQUETAS.contains(etiqueta),"Etiqueta inválida.");
        UUID id=UUID.randomUUID();
        byte[] pdf=montarPdf(c,area.modulosLabs(),u,nomeUnidade(c,u),modelo,p.inicio(),p.fim(),
            filtroArea,filtroEquip,conta.getUsername(),id,false);
        String resumo=sha256(pdf);
        String nome=db.sql("SELECT coalesce(nullif(trim(nome),''),identidade) FROM admin.pessoa WHERE id=?")
            .param(conta.pessoa).query(String.class).single();
        db.sql("""
            INSERT INTO labs.relatorio_v2(id,organizacao_id,unidade_id,modelo,titulo,inicio,fim,etiqueta,
                estado,revisao,vinculo_id,autor,resumo,arquivo)
            VALUES (?,?,?,?,?,?,?,?,'Pendente',1,?,?,?,?)
            """).params(id,c.organizacaoId(),u,modelo.codigo(),modelo.titulo(),p.inicio(),p.fim(),
                etiqueta,vinculo,conta.getUsername(),resumo,pdf).update();
        db.sql("""
            INSERT INTO labs.relatorio_v2_evento(relatorio_id,revisao,acao,detalhe,registro_profissional,
                vinculo_id,nome,autor,papel,resumo)
            VALUES (?,1,'emitir',?,'',?,?,?,?,?)
            """).params(id,"Emissão arquivada · "+etiqueta,vinculo,nome,conta.getUsername(),c.papel(),resumo).update();
        return ResponseEntity.status(CREATED).body(Map.of("id",id,"resumo",resumo,"revisao",1));
    }

    @PostMapping("/acao")
    @Transactional
    public Map<String,Object> acao(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                                   @RequestBody PedidoAcao p) {
        var area=areaAutorizada(conta,vinculo);
        var c=area.contexto();
        UUID u=resolverUnidade(c,p.unidade());
        exigir(p.id()!=null && p.acao()!=null && Set.of("classificar","assinar","cancelar").contains(p.acao()),
            "Ação desconhecida.");
        boolean assinar="assinar".equals(p.acao());
        boolean cancelar="cancelar".equals(p.acao());
        if (assinar && !"administrador".equals(c.papel()) && !area.permissoes().contains("conferir_liberar_resultados"))
            throw new Falha(FORBIDDEN,"Seu perfil não pode assinar relatórios.");
        if (cancelar && !"administrador".equals(c.papel()))
            throw new Falha(FORBIDDEN,"Somente a administração pode cancelar relatórios pendentes.");

        record Atual(String estado,String etiqueta,int revisao,String resumo) {}
        var atual=db.sql("""
            SELECT estado,etiqueta,revisao,resumo FROM labs.relatorio_v2
            WHERE organizacao_id=? AND unidade_id=? AND id=? FOR UPDATE
            """).params(c.organizacaoId(),u,p.id()).query(Atual.class).optional()
            .orElseThrow(()->new Falha(NOT_FOUND,"Relatório indisponível."));
        if (atual.revisao()!=p.revisao() || !atual.resumo().equals(p.resumo()))
            throw new Falha(CONFLICT,"O relatório foi alterado. Atualize a lista.");
        if ("Cancelado".equals(atual.estado()))
            throw new Falha(CONFLICT,"Relatório cancelado não aceita alterações.");
        if (cancelar && "Assinado".equals(atual.estado()))
            throw new Falha(CONFLICT,"Relatórios assinados são imutáveis e não podem ser cancelados.");
        if (assinar && !"Pendente".equals(atual.estado()))
            throw new Falha(CONFLICT,"Este relatório já foi assinado.");

        String novaEtiqueta=atual.etiqueta();
        String novoEstado=atual.estado();
        String detalhe;
        String regProf="";
        if ("classificar".equals(p.acao())) {
            novaEtiqueta=texto(p.detalhe(),40);
            exigir(ETIQUETAS.contains(novaEtiqueta) && !novaEtiqueta.equals(atual.etiqueta()),"Escolha outra etiqueta.");
            detalhe="Etiqueta alterada para "+novaEtiqueta;
        } else {
            exigir(p.confirmar() && p.senha()!=null && !p.senha().isBlank() && p.senha().length()<=256,
                "Confirme a declaração e informe sua senha.");
            limitar(conta.pessoa);
            var hash=db.sql("SELECT senha_hash FROM admin.conta_cliente WHERE pessoa_id=?")
                .param(conta.pessoa).query(String.class).single();
            exigir(encoder.matches(p.senha(),hash),"Não foi possível confirmar sua senha.");
            synchronized (this) { tentativas.remove(conta.pessoa); }
            if (assinar) {
                novoEstado="Assinado";
                detalhe=DECLARACAO;
                regProf=p.registroProfissional()==null || p.registroProfissional().isBlank()
                    ? "" : texto(p.registroProfissional(),60);
            } else {
                novoEstado="Cancelado";
                detalhe=texto(p.detalhe(),500);
            }
        }

        int novaRev=atual.revisao()+1;
        String nome=db.sql("SELECT coalesce(nullif(trim(nome),''),identidade) FROM admin.pessoa WHERE id=?")
            .param(conta.pessoa).query(String.class).single();
        db.sql("UPDATE labs.relatorio_v2 SET estado=?,etiqueta=?,revisao=? WHERE organizacao_id=? AND unidade_id=? AND id=?")
            .params(novoEstado,novaEtiqueta,novaRev,c.organizacaoId(),u,p.id()).update();
        db.sql("""
            INSERT INTO labs.relatorio_v2_evento(relatorio_id,revisao,acao,detalhe,registro_profissional,
                vinculo_id,nome,autor,papel,resumo)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            """).params(p.id(),novaRev,p.acao(),detalhe,regProf,vinculo,nome,conta.getUsername(),c.papel(),atual.resumo()).update();
        return Map.of("revisao",novaRev,"estado",novoEstado,"etiqueta",novaEtiqueta);
    }

    @GetMapping("/arquivo")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<byte[]> baixar(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                                         @RequestParam(required=false) UUID unidade,@RequestParam UUID id) {
        var area=areaAutorizada(conta,vinculo);
        UUID u=resolverUnidade(area.contexto(),unidade);
        record Bin(String modelo,byte[] arquivo) {}
        var bin=db.sql("SELECT modelo,arquivo FROM labs.relatorio_v2 WHERE organizacao_id=? AND unidade_id=? AND id=?")
            .params(area.contexto().organizacaoId(),u,id).query(Bin.class).optional()
            .orElseThrow(()->new Falha(NOT_FOUND,"Relatório indisponível."));
        return ResponseEntity.ok()
            .header("Content-Type","application/pdf")
            .header("Cache-Control","no-store")
            .header("Content-Disposition","attachment; filename=relatorio-"+bin.modelo()+"-"+id.toString().substring(0,8)+".pdf")
            .body(bin.arquivo());
    }

    @GetMapping("/comprovante")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<byte[]> comprovante(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                                              @RequestParam(required=false) UUID unidade,@RequestParam UUID id) {
        var area=areaAutorizada(conta,vinculo);
        var c=area.contexto();
        UUID u=resolverUnidade(c,unidade);
        var doc=carregarDocumentos(c.organizacaoId(),u).stream().filter(d->d.id().equals(id)).findFirst()
            .orElseThrow(()->new Falha(NOT_FOUND,"Relatório indisponível."));
        byte[] pdf=montarComprovante(c,nomeUnidade(c,u),doc);
        return ResponseEntity.ok()
            .header("Content-Type","application/pdf")
            .header("Cache-Control","no-store")
            .header("Content-Disposition","attachment; filename=comprovante-"+id.toString().substring(0,8)+".pdf")
            .body(pdf);
    }

    @GetMapping("/verificar")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Verificacao verificar(@AuthenticationPrincipal Conta conta,@PathVariable UUID vinculo,
                                 @RequestParam(required=false) UUID unidade,@RequestParam String resumo) {
        var area=areaAutorizada(conta,vinculo);
        UUID u=resolverUnidade(area.contexto(),unidade);
        String hash=texto(resumo,64).toLowerCase(Locale.ROOT);
        exigir(hash.matches("[0-9a-f]{64}"),"Informe um código SHA-256 válido de 64 caracteres hexadecimais.");
        var encontrado=carregarDocumentos(area.contexto().organizacaoId(),u).stream()
            .filter(d->d.resumo().equalsIgnoreCase(hash)).findFirst();
        if (encontrado.isEmpty())
            return new Verificacao(false,false,null,null,null,null,null,null,null,null,null,null,null,null);
        var d=encontrado.get();
        boolean integro=d.eventos().stream().allMatch(e->d.resumo().equals(e.resumo()));
        var assinatura=d.eventos().stream().filter(e->"assinar".equals(e.acao())).findFirst();
        return new Verificacao(true,integro,d.id(),d.titulo(),d.modelo(),d.estado(),d.etiqueta(),
            d.inicio(),d.fim(),d.autor(),d.criadoEm(),
            assinatura.map(Evento::nome).orElse(null),
            assinatura.map(Evento::registroProfissional).orElse(null),
            assinatura.map(Evento::criadoEm).orElse(null));
    }

    // ==================== Geração de PDFs multiempresa ====================

    private static Font f(int size,boolean bold,Color color) {
        return FontFactory.getFont(FontFactory.HELVETICA,size,bold?Font.BOLD:Font.NORMAL,color);
    }
    private static Color suave(Color c) {
        return new Color((c.getRed()+255*9)/10,(c.getGreen()+255*9)/10,(c.getBlue()+255*9)/10);
    }
    private static String num(BigDecimal n,String suf) {
        return n==null ? "—" : n.setScale(1,RoundingMode.HALF_UP).toPlainString().replace('.',',')+suf;
    }
    private static PdfPTable tabela(Color marca,float[] w,String... cols) {
        var t=new PdfPTable(w);
        t.setWidthPercentage(100);
        t.setSpacingBefore(6);
        t.setSpacingAfter(8);
        t.setHeaderRows(1);
        t.setSplitLate(false);
        for (String h:cols) {
            var cell=new PdfPCell(new Phrase(h,f(8,true,Color.WHITE)));
            cell.setBackgroundColor(marca);
            cell.setPadding(5);
            cell.setBorderColor(marca);
            t.addCell(cell);
        }
        return t;
    }
    private static void linha(PdfPTable t,Color bg,String... vals) {
        Color borda=new Color(220,224,214);
        boolean alt=t.size()%2==0;
        for (String v:vals) {
            var cell=new PdfPCell(new Phrase(v==null||v.isBlank()?"—":v,f(8,false,new Color(32,40,32))));
            cell.setPadding(4);
            cell.setBorderColor(borda);
            if (alt) cell.setBackgroundColor(bg);
            t.addCell(cell);
        }
    }

    private byte[] montarPdf(PortalCliente.Contexto c,List<String> modulos,UUID u,String unidade,
                             Modelo modelo,LocalDate inicio,LocalDate fim,String filtroArea,String filtroEquip,
                             String autor,UUID id,boolean previa) {
        Color marca=RelatorioCQ.corMarca(c.cor());
        Color bg=suave(marca);
        var out=new ByteArrayOutputStream();
        var doc=new Document(PageSize.A4.rotate(),28,28,32,38);
        var instDados=institucional.carregar(c.organizacaoId(),false);
        String linhaInst=institucional.linhaIdentificacao(c.organizacaoId());
        String linhaCont=institucional.linhaContato(c.organizacaoId());
        String rodapeInst=instDados.rodapeDocumentos();
        try {
            var writer=PdfWriter.getInstance(doc,out);
            String ref=previa?"PRÉVIA · NÃO ARQUIVADA":id.toString();
            String rodapeTexto=(rodapeInst.isBlank()?c.empresa()+" · "+unidade+" · "+modelo.titulo():rodapeInst)+" · "+ref;
            writer.setPageEvent(new PdfPageEventHelper() {
                @Override public void onEndPage(PdfWriter w,Document p) {
                    ColumnText.showTextAligned(w.getDirectContent(),Element.ALIGN_LEFT,
                        new Phrase(rodapeTexto,f(8,false,Color.GRAY)),
                        p.left(),16,0);
                    ColumnText.showTextAligned(w.getDirectContent(),Element.ALIGN_RIGHT,
                        new Phrase("Página "+w.getPageNumber(),f(8,false,Color.GRAY)),p.right(),16,0);
                }
            });
            doc.open();
            doc.add(new Paragraph(c.empresa()+" · "+unidade,f(10,true,marca)));
            if (!linhaInst.isBlank()) doc.add(new Paragraph(linhaInst,f(8,false,new Color(60,68,60))));
            if (!linhaCont.isBlank()) doc.add(new Paragraph(linhaCont,f(8,false,Color.GRAY)));
            var h1=new Paragraph(modelo.titulo(),f(18,true,marca));
            h1.setSpacingAfter(4);
            doc.add(h1);
            doc.add(new Paragraph(modelo.descricao(),f(9,false,new Color(89,98,88))));

            var meta=tabela(marca,new float[]{2,2,2,3},"Período","Emitido em","Responsável","Identificador");
            linha(meta,bg,DATA.format(inicio)+" a "+DATA.format(fim),DATA_HORA.format(Instant.now()),autor,ref);
            doc.add(meta);
            if (filtroArea!=null || filtroEquip!=null) {
                var filtrosTxt=new ArrayList<String>();
                if (filtroArea!=null) filtrosTxt.add("Área: "+filtroArea);
                if (filtroEquip!=null) filtrosTxt.add("Equipamento: "+filtroEquip);
                doc.add(new Paragraph("Filtros aplicados · "+String.join(" · ",filtrosTxt),f(8,true,marca)));
            }

            boolean tudo="consolidado".equals(modelo.codigo()) || "pacote_regulatorio".equals(modelo.codigo());
            if ("cq_operacional".equals(modelo.codigo()) && modulos.contains("controle_qualidade"))
                secaoCQOperacional(doc,marca,bg,c.organizacaoId(),u,inicio,fim,filtroArea,filtroEquip);
            if ((tudo || "cq_operacional".equals(modelo.codigo()) || "westgard_pos".equals(modelo.codigo())) && modulos.contains("controle_qualidade"))
                secaoCQ(doc,marca,bg,c.organizacaoId(),u,inicio,fim,"westgard_pos".equals(modelo.codigo()),filtroArea,filtroEquip);
            if ((tudo || "reagentes_rastreabilidade".equals(modelo.codigo())) && modulos.contains("estoque_reagentes"))
                secaoEstoque(doc,marca,bg,c.organizacaoId(),u);
            if ((tudo || "temperatura_consolidado".equals(modelo.codigo())) && modulos.contains("manutencao_temperaturas"))
                secaoTemperatura(doc,marca,bg,c.organizacaoId(),u,inicio,fim);
            if ((tudo || "manutencao_indicadores".equals(modelo.codigo())) && modulos.contains("manutencao_temperaturas"))
                secaoManutencao(doc,marca,bg,c.organizacaoId(),u);

            if ("pacote_regulatorio".equals(modelo.codigo())) {
                var sig=new PdfPTable(2);
                sig.setWidthPercentage(100);
                sig.setSpacingBefore(14);
                sig.setKeepTogether(true);
                String rtLabel=instDados.responsavelTecnico().isBlank()
                    ? "Responsável Técnico (CRF / CRBM / CRM)"
                    : instDados.responsavelTecnico()+(instDados.registroConselho().isBlank()?"":" · "+instDados.registroConselho());
                for (String cargo:new String[]{rtLabel,"Supervisão da Qualidade"}) {
                    var cell=new PdfPCell();
                    cell.setBorder(Rectangle.NO_BORDER);
                    cell.addElement(new Paragraph("____________________________________________",f(8,false,Color.DARK_GRAY)));
                    cell.addElement(new Paragraph(cargo,f(8,true,Color.DARK_GRAY)));
                    cell.addElement(new Paragraph("Data: ____/____/________",f(8,false,Color.GRAY)));
                    sig.addCell(cell);
                }
                doc.add(sig);
            }
            var rod=new Paragraph("Emitido via Hexxon Labs ("+c.empresa()+") · Referência regulatória ANVISA RDC 978/2025 e RDC 786/2023.",
                f(8,false,Color.GRAY));
            rod.setSpacingBefore(10);
            rod.setAlignment(Element.ALIGN_CENTER);
            doc.add(rod);
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new Falha(INTERNAL_SERVER_ERROR,"Não foi possível gerar o relatório em PDF.");
        }
    }

    private void secaoCQOperacional(Document doc,Color marca,Color bg,UUID org,UUID u,LocalDate inicio,LocalDate fim,
                                    String filtroArea,String filtroEquip) throws DocumentException {
        record Ponto(UUID referencia,String area,String nome,String nivel,String lote,String equipamento,
                     BigDecimal alvo,BigDecimal dp,BigDecimal valor,String sinais,LocalDate posData) {}
        var pontos=db.sql("""
            SELECT r.id AS referencia,r.area,r.nome,r.nivel,r.lote,coalesce(r.equipamento,'') AS equipamento,
                   r.alvo,r.dp,l.valor,coalesce(l.sinais_gravados,'') AS sinais,l.pos_data
            FROM (SELECT DISTINCT ON (id) * FROM labs.cq_leitura ORDER BY id,revisao DESC) l
            JOIN labs.cq_referencia r ON r.id=l.referencia
            WHERE r.organizacao_id=? AND r.unidade_id=? AND NOT l.anulada AND l.data BETWEEN ? AND ?
              AND (?='' OR r.area=?)
              AND (?='' OR strpos(lower(coalesce(r.equipamento,'')),lower(?))>0)
            ORDER BY r.area,r.nome,r.nivel,l.data
            """).params(org,u,inicio,fim,
                filtroArea==null?"":filtroArea,filtroArea==null?"":filtroArea,
                filtroEquip==null?"":filtroEquip,filtroEquip==null?"":filtroEquip)
            .query(Ponto.class).list();
        var porRef=new LinkedHashMap<UUID,List<Ponto>>();
        for (var pt:pontos) porRef.computeIfAbsent(pt.referencia(),k->new ArrayList<>()).add(pt);
        var p=new Paragraph("Resumo Estatístico Operacional de CQ ("+porRef.size()+" referências · "+pontos.size()+" medições)",
            f(11,true,marca));
        p.setSpacingBefore(6);
        doc.add(p);
        var t=tabela(marca,new float[]{11,17,11,13,6,11,12,8,11},
            "Área","Exame","Material / nível","Lote / Equipamento","N","Alvo / DP","Média / DP","CV%","Conformidade");
        if (porRef.isEmpty()) linha(t,bg,"Nenhuma referência com medições neste recorte.","","","","","","","","");
        for (var grupo:porRef.values()) {
            var ref=grupo.getFirst();
            var vals=grupo.stream().map(Ponto::valor).filter(Objects::nonNull).mapToDouble(BigDecimal::doubleValue).toArray();
            String mediaDp="Qualitativo",cvTxt="—";
            if (vals.length>0) {
                double media=Arrays.stream(vals).average().orElse(0);
                double dp=0;
                if (vals.length>1) {
                    double s2=0;
                    for (double v:vals) s2+=(v-media)*(v-media);
                    dp=Math.sqrt(s2/(vals.length-1));
                }
                mediaDp=String.format(Locale.forLanguageTag("pt-BR"),"%.2f / %.2f",media,dp);
                cvTxt=Math.abs(media)>1e-9?String.format(Locale.forLanguageTag("pt-BR"),"%.1f%%",Math.abs(dp/media)*100):"—";
            }
            long semSinal=grupo.stream().filter(x->x.sinais().isBlank()).count();
            long pct=Math.round(100.0*semSinal/grupo.size());
            String alvoDp=ref.alvo()==null?"—":num(ref.alvo(),"")+(ref.dp()==null?"":" / "+num(ref.dp(),""));
            String loteEq=ref.lote()+(ref.equipamento().isBlank()?"":" · "+ref.equipamento());
            linha(t,bg,ref.area(),ref.nome(),ref.nivel(),loteEq,String.valueOf(grupo.size()),
                alvoDp,mediaDp,cvTxt,pct+"% ("+semSinal+"/"+grupo.size()+")");
        }
        doc.add(t);
    }

    private void secaoCQ(Document doc,Color marca,Color bg,UUID org,UUID u,LocalDate inicio,LocalDate fim,
                         boolean somenteAlertas,String filtroArea,String filtroEquip)
            throws DocumentException {
        record Row(String area,String nome,String nivel,LocalDate data,String rodada,BigDecimal valor,String observado,
                   String sinais,LocalDate posData,BigDecimal posValor,String loteReagente,String autor,BigDecimal cvLimite) {}
        var rows=db.sql("""
            SELECT r.area,r.nome,r.nivel,l.data,l.rodada,l.valor,l.observado,
                   coalesce(l.sinais_gravados,'') AS sinais,l.pos_data,l.pos_valor,
                   coalesce(rg.codigo,'') AS lote_reagente,p.identidade AS autor,coalesce(l.cv_limite,r.limite) cv_limite
            FROM (
                SELECT DISTINCT ON (id) * FROM labs.cq_leitura ORDER BY id,revisao DESC
            ) l
            JOIN labs.cq_referencia r ON r.id=l.referencia
            LEFT JOIN labs.registro rg ON rg.id=l.reagente_id AND rg.rotina='reagentes'
            JOIN admin.vinculo v ON v.id=l.vinculo_id JOIN admin.pessoa p ON p.id=v.pessoa_id
            WHERE r.organizacao_id=? AND r.unidade_id=? AND NOT l.anulada
              AND l.data BETWEEN ? AND ?
              AND (?=false OR coalesce(l.sinais_gravados,'')<>'' OR l.pos_data IS NOT NULL)
              AND (?='' OR r.area=?)
              AND (?='' OR strpos(lower(coalesce(r.equipamento,'')),lower(?))>0)
            ORDER BY l.data DESC,r.area,r.nome
            """).params(org,u,inicio,fim,somenteAlertas,
                filtroArea==null?"":filtroArea,filtroArea==null?"":filtroArea,
                filtroEquip==null?"":filtroEquip,filtroEquip==null?"":filtroEquip).query(Row.class).list();
        var p=new Paragraph("Controle de Qualidade · "+(somenteAlertas?"Westgard e Pós-Calibração":"Medições no período")
            +" ("+rows.size()+")",f(11,true,marca));
        p.setSpacingBefore(6);
        doc.add(p);
        var t=tabela(marca,new float[]{10,16,10,9,10,12,13,10,10},
            "Área","Exame","Material / nível","Data","Rodada","Resultado","Sinais / Pós-CQ","Lote reagente","Responsável");
        if (rows.isEmpty()) linha(t,bg,"Nenhum registro de CQ no período selecionado.","","","","","","","","");
        for (var r:rows) {
            String res=r.observado()!=null ? r.observado() : num(r.valor(),"");
            if (r.cvLimite()!=null) res+="\nCV limite "+num(r.cvLimite(),"")+"%";
            String pos=r.posData()!=null ? "Pós "+num(r.posValor(),"")+" ("+DATA.format(r.posData())+")" : "";
            String sig=(r.sinais().isEmpty()?"Sem sinal":r.sinais())+(pos.isEmpty()?"":" · "+pos);
            linha(t,bg,r.area(),r.nome(),r.nivel(),DATA.format(r.data()),r.rodada(),res,sig,r.loteReagente(),r.autor());
        }
        doc.add(t);
    }

    private void secaoEstoque(Document doc,Color marca,Color bg,UUID org,UUID u) throws DocumentException {
        record Row(String nome,String codigo,String fabricante,LocalDate prazo,int saldo,int emUso,
                   boolean encerrado,long usosCq) {}
        var rows=db.sql("""
            SELECT r.nome,r.codigo,r.fabricante,r.prazo,r.saldo,r.em_uso,r.encerrado,
                   (SELECT count(DISTINCT id) FROM labs.cq_leitura WHERE reagente_id=r.id) AS usos_cq
            FROM labs.registro r
            WHERE r.organizacao_id=? AND r.unidade_id=? AND r.rotina='reagentes'
            ORDER BY r.encerrado,r.prazo,r.nome
            """).params(org,u).query(Row.class).list();
        long pend=db.sql("SELECT count(*) FROM labs.pendencias_estoque WHERE organizacao_id=? AND unidade_id=?")
            .params(org,u).query(Long.class).single();
        var p=new Paragraph("Estoque e Rastreabilidade de Reagentes ("+rows.size()+" lotes · "+pend+" pendentes de conciliação)",
            f(11,true,marca));
        p.setSpacingBefore(6);
        doc.add(p);
        var t=tabela(marca,new float[]{22,14,16,10,9,9,10,10},
            "Reagente","Lote","Fabricante","Validade","Em estoque","Em uso","Situação","Medições CQ");
        if (rows.isEmpty()) linha(t,bg,"Nenhum lote cadastrado nesta unidade.","","","","","","","");
        LocalDate hoje=LocalDate.now();
        for (var r:rows) {
            String sit=r.encerrado()?"Arquivado":r.prazo().isBefore(hoje)?"Vencido":r.emUso()>0?"Em uso":"Em estoque";
            linha(t,bg,r.nome(),r.codigo(),r.fabricante(),DATA.format(r.prazo()),
                String.valueOf(r.saldo()),String.valueOf(r.emUso()),sit,String.valueOf(r.usosCq()));
        }
        doc.add(t);
    }

    private void secaoTemperatura(Document doc,Color marca,Color bg,UUID org,UUID u,LocalDate inicio,LocalDate fim)
            throws DocumentException {
        record Row(String ponto,String codigo,LocalDate data,String periodo,BigDecimal min,BigDecimal max,
                   BigDecimal umidade,String situacao,String acao,String autor) {}
        var rows=db.sql("""
            SELECT p.nome AS ponto,p.codigo,m.data,m.periodo,m.temp_min AS min,m.temp_max AS max,
                   m.umidade,m.situacao,m.acao_corretiva AS acao,pe.identidade AS autor
            FROM labs.temperatura_medicao m
            JOIN labs.temperatura_ponto p ON p.id=m.ponto_id
            JOIN admin.vinculo v ON v.id=m.vinculo_id JOIN admin.pessoa pe ON pe.id=v.pessoa_id
            WHERE m.organizacao_id=? AND m.unidade_id=? AND NOT m.anulada AND m.data BETWEEN ? AND ?
            ORDER BY m.data DESC,m.hora DESC
            """).params(org,u,inicio,fim).query(Row.class).list();
        long nc=rows.stream().filter(r->"NAO_CONFORME".equals(r.situacao())).count();
        var p=new Paragraph("Controle Térmico ("+rows.size()+" leituras · "+nc+" não conformes)",f(11,true,marca));
        p.setSpacingBefore(6);
        doc.add(p);
        var t=tabela(marca,new float[]{18,9,9,10,10,8,11,15,10},
            "Ponto","Data","Período","Mín OUT","Máx OUT","UR","Situação","Ação corretiva","Responsável");
        if (rows.isEmpty()) linha(t,bg,"Nenhuma leitura térmica no período selecionado.","","","","","","","","");
        for (var r:rows) {
            linha(t,bg,r.ponto()+" ("+r.codigo()+")",DATA.format(r.data()),r.periodo(),
                num(r.min()," °C"),num(r.max()," °C"),num(r.umidade(),"%"),
                "NAO_CONFORME".equals(r.situacao())?"Não conforme":"Conforme",r.acao(),r.autor());
        }
        doc.add(t);
    }

    private void secaoManutencao(Document doc,Color marca,Color bg,UUID org,UUID u) throws DocumentException {
        record Row(String nome,String codigo,String tipo,String tecnico,LocalDate realizada,LocalDate prazo,
                   boolean encerrado,boolean anulada) {}
        var rows=db.sql("""
            SELECT nome,codigo,manutencao_tipo AS tipo,manutencao_tecnico AS tecnico,
                   manutencao_data AS realizada,prazo,encerrado,manutencao_anulada AS anulada
            FROM labs.registro
            WHERE organizacao_id=? AND unidade_id=? AND rotina='equipamentos' AND NOT manutencao_anulada
            ORDER BY encerrado,prazo,nome
            """).params(org,u).query(Row.class).list();
        LocalDate hoje=LocalDate.now();
        long atrasadas=rows.stream().filter(r->!r.encerrado() && r.prazo().isBefore(hoje)).count();
        var p=new Paragraph("Equipamentos e Manutenção ("+rows.size()+" fichas · "+atrasadas+" em atraso)",f(11,true,marca));
        p.setSpacingBefore(6);
        doc.add(p);
        var t=tabela(marca,new float[]{22,13,12,17,12,12,12},
            "Equipamento","Patrimônio","Tipo","Técnico","Última realização","Próxima prevista","Situação");
        if (rows.isEmpty()) linha(t,bg,"Nenhuma ficha de manutenção cadastrada nesta unidade.","","","","","","");
        for (var r:rows) {
            String sit=r.encerrado()?"Concluída":r.prazo().isBefore(hoje)?"Em atraso":"Agendada";
            linha(t,bg,r.nome(),r.codigo(),r.tipo(),r.tecnico(),
                r.realizada()==null?"—":DATA.format(r.realizada()),
                r.encerrado()?"—":DATA.format(r.prazo()),sit);
        }
        doc.add(t);
    }

    private byte[] montarComprovante(PortalCliente.Contexto c,String unidade,Documento d) {
        Color marca=RelatorioCQ.corMarca(c.cor());
        Color bg=suave(marca);
        var out=new ByteArrayOutputStream();
        var doc=new Document(PageSize.A4,36,36,36,40);
        try {
            PdfWriter.getInstance(doc,out);
            doc.open();
            doc.add(new Paragraph(c.empresa()+" · "+unidade,f(10,true,marca)));
            doc.add(new Paragraph("Comprovante de Integridade e Assinatura · "+d.titulo(),f(16,true,marca)));
            var info=tabela(marca,new float[]{2,2,3},"Situação","Etiqueta","Período");
            linha(info,bg,d.estado(),d.etiqueta(),DATA.format(d.inicio())+" a "+DATA.format(d.fim()));
            doc.add(info);
            doc.add(new Paragraph("Identificador: "+d.id()+"\nSHA-256 do PDF original: "+d.resumo()
                +"\nEmitido por "+d.autor()+" em "+DATA_HORA.format(d.criadoEm().toInstant()),f(9,false,Color.DARK_GRAY)));
            var ev=tabela(marca,new float[]{2,3,4},"Revisão e ação","Responsável","Detalhe / Registro");
            for (var e:d.eventos()) {
                String reg=e.registroProfissional().isEmpty()?"":"Registro: "+e.registroProfissional()+"\n";
                linha(ev,bg,"Rev. "+e.revisao()+" · "+e.acao()+"\n"+DATA_HORA.format(e.criadoEm().toInstant()),
                    e.nome()+"\n"+e.autor()+" ("+e.papel()+")",reg+e.detalhe());
            }
            doc.add(ev);
            doc.add(new Paragraph("Relatórios assinados são imutáveis. Confira o SHA-256 na Central de Relatórios do Hexxon Labs.",
                f(8,false,Color.GRAY)));
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new Falha(INTERNAL_SERVER_ERROR,"Não foi possível gerar o comprovante.");
        }
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> falha(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));
    }
}
