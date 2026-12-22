package br.com.hexxon.admin;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static org.springframework.http.HttpStatus.*;
import br.com.hexxon.admin.GestaoEmpresaService.Falha;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/cq")
class Qualidade {
    private final RotinasLabs rotinas;
    private final JdbcClient db;
    private final CatalogoCQ catalogo;
    private final ImportacoesCQ importacoes;
    static final Set<String> AREAS=Set.of("bioquimica","coagulacao","hematologia","imunologia",
        "parasitologia","microbiologia","uroanalise");

    Qualidade(RotinasLabs rotinas,JdbcClient db,CatalogoCQ catalogo,ImportacoesCQ importacoes) {
        this.importacoes=importacoes;
        this.catalogo=catalogo;
        this.rotinas=rotinas;
        this.db=db;
    }

    record Parametro(String area,String nome,String lote,String nivel,String equipamento,String medida,
        String modo,BigDecimal alvo,BigDecimal dp,BigDecimal minimo,BigDecimal maximo,BigDecimal percentual,
        String esperado,BigDecimal limite,String fabricante,LocalDate inicio,LocalDate fim,UUID exameId) {}
    record Referencia(UUID id,String area,String nome,String lote,String nivel,String equipamento,String medida,
        String modo,BigDecimal alvo,BigDecimal dp,BigDecimal minimo,BigDecimal maximo,BigDecimal percentual,
        String esperado,BigDecimal limite,String fabricante,LocalDate inicio,LocalDate fim,String autor,OffsetDateTime criadaEm,UUID conjunto,Integer ordem,UUID exameId,boolean ativo,boolean conflito,UUID materialId) {}
    record Entrada(LocalDate data,String rodada,BigDecimal valor,String observado,String nota,BigDecimal cvLimite,String repeticao,UUID origemCaso) {
        Entrada(LocalDate data,String rodada,BigDecimal valor,String observado,String nota) {
            this(data,rodada,valor,observado,nota,null,null,null);
        }
    }
    record Lote(UUID referencia,List<Entrada> linhas,String arquivo,UUID reagente) {}
    record Alteracao(UUID referencia,UUID id,int revisao,String motivo,BigDecimal valor,String observado,
        String nota,LocalDate posData,BigDecimal posValor,BigDecimal cvLimite) {}
    record Registro(UUID referencia,UUID id,int revisao,LocalDate data,String rodada,BigDecimal valor,String observado,
        String nota,String motivo,LocalDate posData,BigDecimal posValor,String autor,OffsetDateTime instante,
        UUID grupo,UUID reagenteId,String loteReagente,BigDecimal primeiraLeitura,BigDecimal segundaLeitura,String segundoAutor,
        String sinaisGravados,Double posCv,boolean anulada,UUID importacaoId,BigDecimal cvLimite,String repeticao,UUID origemCaso) {}
    record Resultado(Registro atual,List<Registro> historico,Double z,Double variacao,boolean pendente,String situacao,List<String> sinais,
        String status,String posStatus) {}
    record Anulacao(UUID referencia,UUID id,int revisao,String motivo,boolean confirmar) {}
    record Anulada(Registro atual,List<Registro> historico) {}
    record Serie(List<Resultado> resultados,Double media,Double desvio,List<Anulada> anuladas) {}

    static void exigir(boolean ok,String erro) {
        if (!ok) throw new Falha(BAD_REQUEST,erro);
    }
    static String texto(String s,int max,boolean obrigatorio) {
        String t=s==null?"":s.strip();
        exigir((!obrigatorio || !t.isBlank()) && t.length()<=max && t.chars().noneMatch(Character::isISOControl),
            "Confira os campos obrigatórios e o tamanho dos textos.");
        return t;
    }
    static boolean numero(BigDecimal n) {
        return n!=null && n.scale()<=8 && n.scale()>=-9 && n.precision()-n.scale()<=10;
    }
    static boolean dataValida(LocalDate d) {
        return d!=null && d.getYear()>=1900 && d.getYear()<=9999;
    }

    @GetMapping("/exames")
    public List<CatalogoCQ.Exame> exames(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                        @RequestParam UUID unidade) {
        return catalogo.listar(rotinas.qualidade(conta,vinculo,unidade).organizacaoId(),unidade);
    }

    @PostMapping("/exames")
    @Transactional
    public CatalogoCQ.Exame cadastrar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                     @RequestParam UUID unidade,@RequestBody CatalogoCQ.Cadastro dados) {
        return catalogo.criar(rotinas.qualidade(conta,vinculo,unidade,"registrar_cq").organizacaoId(),unidade,vinculo,dados,false);
    }

    @PostMapping("/situacao-exame")
    @Transactional
    public CatalogoCQ.Exame situacao(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                    @RequestParam UUID unidade,@RequestBody CatalogoCQ.Mudanca dados) {
        return catalogo.alterar(rotinas.qualidade(conta,vinculo,unidade,"registrar_cq").organizacaoId(),unidade,vinculo,dados);
    }

    @GetMapping("/referencias")
    public List<Referencia> referencias(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                         @RequestParam UUID unidade) {
        var c=rotinas.qualidade(conta,vinculo,unidade);
        return db.sql("""
            SELECT r.id,r.area,r.nome,r.lote,r.nivel,r.equipamento,r.medida,r.modo,r.alvo,r.dp,r.minimo,r.maximo,
                   r.percentual,r.esperado,r.limite,r.fabricante,r.inicio,r.fim,p.identidade autor,r.criada_em,r.conjunto,r.ordem,
                   r.exame_id,coalesce(e.ativo,true) ativo,EXISTS (
                       SELECT FROM labs.cq_referencia outra WHERE outra.exame_id=r.exame_id AND outra.id<>r.id
                       AND outra.material_id IS NULL AND r.material_id IS NULL AND labs.cq_chave(outra.nivel)=labs.cq_chave(r.nivel) AND outra.inicio<=r.fim AND outra.fim>=r.inicio
                   ) conflito,r.material_id
            FROM labs.cq_referencia r JOIN admin.vinculo v ON v.id=r.vinculo_id JOIN admin.pessoa p ON p.id=v.pessoa_id
            LEFT JOIN labs.cq_exame e ON e.id=r.exame_id
            WHERE r.organizacao_id=? AND r.unidade_id=? ORDER BY r.inicio DESC,r.criada_em DESC,r.conjunto,r.ordem,r.id
            """).params(c.organizacaoId(),unidade).query(Referencia.class).list();
    }

    @PostMapping("/referencias")
    @Transactional
    public Map<String,UUID> criar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                 @RequestParam UUID unidade,@RequestBody Parametro p) {
        var c=rotinas.qualidade(conta,vinculo,unidade,"registrar_cq");
        exigir(!"bioquimica".equals(p.area()),"Use Materiais e referências para associar o exame ao material.");
        return Map.of("id",inserirReferencia(c.organizacaoId(),unidade,vinculo,p,null,null));
    }

    private static final Set<String> ANALITOS=Set.of("RBC","HCT","HGB","WBC","PLT","RDW","VPM");
    record Par(String analito,BigDecimal bio,BigDecimal pad,BigDecimal minimo,BigDecimal maximo,BigDecimal percentual) {}
    record Ficha(LocalDate dataBio,LocalDate dataPad,String registroBio,String registroPad,String modo,List<Par> itens) {}
    record Comparativo(UUID ficha,LocalDate dataBio,LocalDate dataPad,String registroBio,String registroPad,String modo,
                       String analito,BigDecimal bio,BigDecimal pad,BigDecimal minimo,BigDecimal maximo,BigDecimal percentual,
                       String autor,OffsetDateTime criadoEm) {}

    @PostMapping("/comparativos")
    @Transactional
    public Map<String,UUID> comparar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                     @RequestParam UUID unidade,@RequestBody Ficha f) {
        var c=rotinas.qualidade(conta,vinculo,unidade,"registrar_cq");
        var hoje=LocalDate.now();
        exigir(dataValida(f.dataBio()) && !f.dataBio().isAfter(hoje)
            && (f.dataPad()==null || dataValida(f.dataPad()) && !f.dataPad().isAfter(hoje)),"Confira as datas da ficha.");
        exigir(f.itens()!=null && !f.itens().isEmpty() && f.itens().size()<=ANALITOS.size(),"Informe os analitos da ficha.");
        var codigos=new HashSet<String>();
        var id=UUID.randomUUID();
        for (var item:f.itens()) {
            exigir(item!=null && item.analito()!=null && ANALITOS.contains(item.analito()) && codigos.add(item.analito())
                && numero(item.bio()) && (item.pad()==null || numero(item.pad())),"Confira os valores e analitos da ficha.");
            boolean faixa="intervalo".equals(f.modo()), pct="porcentagem".equals(f.modo());
            exigir((faixa || pct || "bio".equals(f.modo()))
                && (faixa ? numero(item.minimo()) && numero(item.maximo()) && item.minimo().compareTo(item.maximo())<0
                          : item.minimo()==null && item.maximo()==null)
                && (pct ? numero(item.percentual()) && item.percentual().signum()>0 : item.percentual()==null),
                "Confira os campos do modo de controle.");
            db.sql("""
                INSERT INTO labs.cq_comparativo(ficha,organizacao_id,unidade_id,vinculo_id,data_bio,data_pad,
                    registro_bio,registro_pad,modo,analito,bio,pad,minimo,maximo,percentual)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """).params(id,c.organizacaoId(),unidade,vinculo,f.dataBio(),f.dataPad(),texto(f.registroBio(),80,false),
                    texto(f.registroPad(),80,false),f.modo(),item.analito(),item.bio(),item.pad(),item.minimo(),
                    item.maximo(),item.percentual()).update();
        }
        return Map.of("ficha",id);
    }

    @GetMapping("/comparativos")
    public List<Comparativo> comparativos(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                          @RequestParam UUID unidade,@RequestParam(required=false) LocalDate inicio,
                                          @RequestParam(required=false) LocalDate fim) {
        var c=rotinas.qualidade(conta,vinculo,unidade);
        exigir(inicio==null || fim==null || !fim.isBefore(inicio),"Período inválido.");
        return db.sql("""
            SELECT f.ficha,f.data_bio,f.data_pad,f.registro_bio,f.registro_pad,f.modo,f.analito,f.bio,f.pad,
                   f.minimo,f.maximo,f.percentual,p.identidade autor,f.criado_em
            FROM labs.cq_comparativo f JOIN admin.vinculo v ON v.id=f.vinculo_id JOIN admin.pessoa p ON p.id=v.pessoa_id
            WHERE f.organizacao_id=? AND f.unidade_id=? AND f.data_bio BETWEEN ? AND ?
            ORDER BY f.data_bio DESC,f.criado_em DESC,f.ficha,f.analito
            """).params(c.organizacaoId(),unidade,inicio==null?LocalDate.of(1900,1,1):inicio,
                fim==null?LocalDate.of(9999,12,31):fim).query(Comparativo.class).list();
    }

    record Alvo(BigDecimal media,BigDecimal dp) {}
    record Pncq(String lote,String nivel,String fabricante,String equipamento,LocalDate inicio,LocalDate fim,
                Alvo atividade,Alvo inr,Alvo ttpa,Alvo fibrinogenio) {}

    @PostMapping("/pncq")
    @Transactional
    public Map<String,UUID> pncq(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                @RequestParam UUID unidade,@RequestBody Pncq f) {
        var c=rotinas.qualidade(conta,vinculo,unidade,"registrar_cq");
        String lote=texto(f.lote(),60,true).toUpperCase(Locale.ROOT);
        String[] nomes={"TP - Atividade (%)","TP - INR","TTPa - Tempo (s)","Fibrinogênio (g/L)"};
        String[] medidas={"%","INR","s","g/L"};
        Alvo[] valores={f.atividade(),f.inr(),f.ttpa(),f.fibrinogenio()};
        UUID primeiro=null;
        for (int i=0;i<valores.length;i++) {
            var a=valores[i];
            if (i==3 && a==null) continue;
            exigir(a!=null && numero(a.media()) && numero(a.dp()) && a.dp().signum()>0,
                "Confira a média e o desvio de "+nomes[i]+".");
            var parametro=new Parametro("coagulacao",nomes[i],lote,f.nivel(),f.equipamento(),medidas[i],
                "desvio",a.media(),a.dp(),null,null,null,null,BigDecimal.valueOf(15),
                texto(f.fabricante(),100,true),f.inicio(),f.fim(),null);
            var id=inserirReferencia(c.organizacaoId(),unidade,vinculo,parametro,null,null);
            if (primeiro==null) primeiro=id;
        }
        return Map.of("id",primeiro);
    }

    record Controle(String nivel,String esperado,BigDecimal minimo,BigDecimal maximo) {}
    record Conjunto(String area,String nome,String fabricante,String lote,String equipamento,
                    LocalDate inicio,LocalDate fim,List<Controle> itens) {}

    @PostMapping("/conjuntos")
    @Transactional
    public Map<String,UUID> conjunto(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                     @RequestParam UUID unidade,@RequestBody Conjunto d) {
        var c=rotinas.qualidade(conta,vinculo,unidade,"registrar_cq");
        boolean uro="uroanalise".equals(d.area());
        exigir(uro || "imunologia".equals(d.area()),"Área sem conjunto de controles.");
        exigir(d.itens()!=null && !d.itens().isEmpty() && d.itens().size()<=50,"Informe de 1 a 50 controles.");
        UUID conjunto=UUID.randomUUID(), primeiro=null;
        Set<String> nomes=new HashSet<>();
        int ordem=0;
        for (var item:d.itens()) {
            exigir(item!=null,"Controle ausente.");
            var nivel=texto(item.nivel(),60,true);
            exigir(nomes.add(nivel.toLowerCase(Locale.ROOT)),"Controle repetido no conjunto.");
            boolean faixa=item.minimo()!=null || item.maximo()!=null;
            exigir(!faixa || (uro && texto(item.esperado(),80,false).isEmpty()),"Confira o tipo do controle.");
            var parametro=new Parametro(d.area(),d.nome(),d.lote(),nivel,d.equipamento(),"",
                faixa?"intervalo":"texto",null,null,item.minimo(),item.maximo(),null,item.esperado(),null,
                texto(d.fabricante(),100,true),d.inicio(),d.fim(),null);
            UUID id=inserirReferencia(c.organizacaoId(),unidade,vinculo,parametro,conjunto,++ordem);
            if (primeiro==null) primeiro=id;
        }
        return Map.of("id",primeiro,"conjunto",conjunto);
    }

    private UUID inserirReferencia(UUID empresa,UUID unidade,UUID vinculo,Parametro p,UUID conjunto,Integer ordem) {
        exigir(p.area()!=null && AREAS.contains(p.area()) && p.modo()!=null,"Selecione a área e o tipo de controle.");
        exigir(dataValida(p.inicio()) && dataValida(p.fim()) && !p.fim().isBefore(p.inicio()),"Vigência inválida.");
        boolean z="desvio".equals(p.modo()), faixa="intervalo".equals(p.modo()), pct="percentual".equals(p.modo());
        exigir(switch(p.modo()) {
            case "desvio" -> numero(p.alvo()) && numero(p.dp()) && p.dp().signum()>0 && numero(p.limite()) && p.limite().signum()>=0;
            case "intervalo" -> numero(p.minimo()) && numero(p.maximo()) && p.minimo().compareTo(p.maximo())<0;
            case "percentual" -> numero(p.alvo()) && p.alvo().signum()>0 && numero(p.percentual()) && p.percentual().signum()>0;
            case "texto" -> !texto(p.esperado(),80,true).isEmpty();
            default -> false;
        },"Confira o tipo e os parâmetros da referência.");
        boolean bio="bioquimica".equals(p.area());
        exigir(bio || p.exameId()==null,"O catálogo de exames é exclusivo de Bioquímica.");
        var exame=bio?catalogo.paraReferencia(empresa,unidade,vinculo,p):null;
        return db.sql("""
            INSERT INTO labs.cq_referencia(organizacao_id,unidade_id,area,nome,lote,nivel,equipamento,medida,
                modo,alvo,dp,minimo,maximo,percentual,esperado,limite,fabricante,inicio,fim,vinculo_id,conjunto,ordem,exame_id)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id
            """).params(empresa,unidade,p.area(),bio?exame.nome():texto(p.nome(),100,true),texto(p.lote(),60,true),
                texto(p.nivel(),60,true),texto(p.equipamento(),100,false),bio?exame.medida():texto(p.medida(),24,false),p.modo(),
                z||pct?p.alvo():null,z?p.dp():null,faixa?p.minimo():null,faixa?p.maximo():null,pct?p.percentual():null,
                "texto".equals(p.modo())?p.esperado().strip():null,z?p.limite():null,texto(p.fabricante(),100,false),p.inicio(),p.fim(),vinculo,conjunto,ordem,
                bio?exame.id():null).query(UUID.class).single();
    }

    Referencia buscar(PortalCliente.Conta conta,UUID vinculo,UUID unidade,UUID id) {
        return referencias(conta,vinculo,unidade).stream().filter(r->r.id().equals(id)).findFirst()
            .orElseThrow(()->new Falha(FORBIDDEN,"Referência indisponível nesta unidade."));
    }
    private static void validar(Referencia r,BigDecimal valor,String observado) {
        exigir(r.modo().equals("texto") ? valor==null && !texto(observado,80,true).isEmpty()
            : numero(valor) && (observado==null || observado.isBlank()),"O resultado não corresponde ao tipo da referência.");
    }
    static double z(Referencia r,BigDecimal valor) {
        return (valor.doubleValue()-r.alvo().doubleValue())/r.dp().doubleValue();
    }

    // A posição na série é a da inclusão original, mesmo após uma correção no mesmo dia.
    private String avaliar(Referencia ref,UUID id,Entrada linha,Registro antes) {
        if (ref.exameId()==null || !"desvio".equals(ref.modo())) return null;
        if (antes!=null && antes.valor().compareTo(linha.valor())==0) return antes.sinaisGravados();
        var anteriores=db.sql("""
            SELECT ultima.valor FROM labs.cq_leitura origem
            LEFT JOIN labs.cq_leitura anterior ON anterior.id=? AND anterior.revisao=1
            CROSS JOIN LATERAL (
                SELECT valor,anulada FROM labs.cq_leitura
                WHERE referencia=origem.referencia AND id=origem.id ORDER BY revisao DESC LIMIT 1
            ) ultima
            WHERE origem.referencia=? AND origem.revisao=1 AND origem.data<=? AND NOT ultima.anulada
              AND (anterior.id IS NULL OR (origem.data,origem.instante,origem.id)<(anterior.data,anterior.instante,anterior.id))
            ORDER BY origem.data DESC,origem.instante DESC,origem.id DESC LIMIT 9
            """).params(id,ref.id(),linha.data()).query(BigDecimal.class).list();
        var valores=new ArrayList<Double>();
        for (var v:anteriores.reversed()) valores.add(z(ref,v));
        valores.add(z(ref,linha.valor()));
        return String.join(",",sinais(valores));
    }

    private void gravar(UUID vinculo,Referencia ref,UUID id,Registro antes,Entrada linha,String motivo,
                        LocalDate posData,BigDecimal posValor,ContextoRodada contexto) {
        var limite=linha.cvLimite()!=null?linha.cvLimite():antes!=null?antes.cvLimite():null;
        exigir(linha.cvLimite()==null || "bioquimica".equals(ref.area()),"O limite individual se aplica à Bioquímica.");
        if (linha.cvLimite()!=null) exigir(numero(limite) && limite.signum()>=0,"CV limite inválido.");
        if ("bioquimica".equals(ref.area()) && "desvio".equals(ref.modo())) {
            exigir(limite!=null || antes!=null && ref.materialId()==null,"Informe o CV limite da medição.");
            if (antes==null) {
                exigir(!db.sql("""
                    SELECT id FROM labs.cq_referencia WHERE id=? AND inicio<=? AND (fim IS NULL OR fim>=?) FOR SHARE
                    """).params(ref.id(),linha.data(),linha.data()).query(UUID.class).list().isEmpty(),"Atualize a vigência da referência.");
                boolean repetida=db.sql("""
                    SELECT EXISTS(SELECT FROM labs.cq_leitura l JOIN labs.cq_referencia r ON r.id=l.referencia
                       WHERE (r.material_id=? OR r.id=?) AND r.exame_id=? AND l.data=? AND NOT l.anulada
                       AND NOT EXISTS(SELECT FROM labs.cq_leitura x WHERE x.id=l.id AND x.revisao>l.revisao))
                    """).params(ref.materialId(),ref.id(),ref.exameId(),linha.data()).query(Boolean.class).single();
                exigir(!repetida || !texto(linha.repeticao(),240,false).isBlank(),"Já existe medição nesta data. Justifique a nova dosagem.");
                if (linha.origemCaso()!=null) exigir(db.sql("""
                    SELECT EXISTS(SELECT FROM labs.cq_leitura WHERE referencia=? AND id=? AND data<=?)
                    """).params(ref.id(),linha.origemCaso(),linha.data()).query(Boolean.class).single(),"Origem da dosagem inválida.");
            }
        }
        var sinais=avaliar(ref,id,linha,antes);
        db.sql("""
            INSERT INTO labs.cq_leitura(id,revisao,referencia,data,rodada,valor,observado,nota,motivo,pos_data,pos_valor,vinculo_id,
                grupo,reagente_id,primeira_leitura,segunda_leitura,segundo_autor,sinais_gravados,importacao_id,cv_limite,repeticao,origem_caso)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """).params(id,antes==null?1:antes.revisao()+1,ref.id(),linha.data(),texto(linha.rodada(),48,true),linha.valor(),
                linha.valor()==null?texto(linha.observado(),80,true):null,texto(linha.nota(),240,false),motivo,posData,posValor,vinculo,
                contexto.grupo(),contexto.reagente(),contexto.primeira(),contexto.segunda(),contexto.segundoAutor(),sinais,contexto.importacao(),limite,
                antes==null?texto(linha.repeticao(),240,false):antes.repeticao(),antes==null?linha.origemCaso():antes.origemCaso()).update();
        if(ref.materialId()!=null && (antes==null || antes.valor().compareTo(linha.valor())!=0))
            reavaliarSeguintes(vinculo,id,ref.id());
    }

    // A maior janela do motor atual tem dez pontos. A ordem usa a revisão original,
    // inclusive quando a correção ou inclusão retroativa chega muito depois da leitura.
    private void reavaliarSeguintes(UUID vinculo,UUID origem,UUID referencia) {
        record Ponto(UUID id,int revisao,double z,String sinais,boolean seguinte) {}
        var janela=db.sql("""
            WITH pontos AS (
                SELECT raiz.id,atual.revisao,(atual.valor::float8-r.alvo::float8)/r.dp::float8 z,
                       atual.sinais_gravados sinais,raiz.data,raiz.instante,
                       (raiz.data,raiz.instante,raiz.id)>(base.data,base.instante,base.id) seguinte
                FROM labs.cq_leitura raiz JOIN labs.cq_referencia r ON r.id=raiz.referencia
                JOIN labs.cq_leitura base ON base.id=? AND base.revisao=1
                CROSS JOIN LATERAL (SELECT * FROM labs.cq_leitura a WHERE a.id=raiz.id ORDER BY revisao DESC LIMIT 1) atual
                WHERE raiz.referencia=? AND raiz.revisao=1 AND r.material_id IS NOT NULL AND NOT atual.anulada
            )
            SELECT id,revisao,z,sinais,seguinte FROM (
                (SELECT * FROM pontos WHERE NOT seguinte ORDER BY data DESC,instante DESC,id DESC LIMIT 9)
                UNION ALL (SELECT * FROM pontos WHERE seguinte ORDER BY data,instante,id LIMIT 9)
            ) janela ORDER BY data,instante,id
            """).params(origem,referencia).query(Ponto.class).list();
        var valores=new ArrayList<Double>();
        for(var ponto:janela) {
            valores.add(ponto.z());
            if(!ponto.seguinte()) continue;
            String novos=String.join(",",sinais(valores));
            if(novos.equals(ponto.sinais())) continue;
            db.sql("""
                INSERT INTO labs.cq_leitura(id,revisao,referencia,data,rodada,valor,observado,nota,motivo,pos_data,
                    pos_valor,vinculo_id,grupo,reagente_id,primeira_leitura,segunda_leitura,segundo_autor,
                    sinais_gravados,importacao_id,cv_limite,repeticao,origem_caso)
                SELECT id,revisao+1,referencia,data,rodada,valor,observado,nota,?,pos_data,pos_valor,?,
                    grupo,reagente_id,primeira_leitura,segunda_leitura,segundo_autor,?,importacao_id,cv_limite,repeticao,origem_caso
                FROM labs.cq_leitura WHERE id=? AND revisao=?
                """).params("Sinais reavaliados após alteração da série · "+origem,vinculo,novos,ponto.id(),ponto.revisao()).update();
        }
    }

    record ItemRodada(UUID referencia,BigDecimal valor,String observado,BigDecimal segunda) {}
    record Rodada(String area,LocalDate data,String rodada,UUID reagente,String nota,String segundoAutor,List<ItemRodada> itens) {}
    record ContextoRodada(UUID grupo,UUID reagente,BigDecimal primeira,BigDecimal segunda,String segundoAutor,UUID importacao) {}

    record Reagente(UUID id,String nome,String codigo,String fabricante,LocalDate recebimento,
                     LocalDate prazo,boolean encerrado) {}
    record Uso(UUID id,UUID grupo,String area,String nome,String nivel,String lote,LocalDate data,
               String rodada,int revisao,boolean anulada,String autor) {}
    record Rastreabilidade(Reagente reagente,List<Uso> medicoes) {}

    private static final String LOTES="""
        SELECT id,nome,codigo,fabricante,recebimento,prazo,encerrado
        FROM labs.registro WHERE organizacao_id=? AND unidade_id=? AND rotina='reagentes'
        """;

    @GetMapping("/reagentes")
    public List<Reagente> reagentes(@AuthenticationPrincipal PortalCliente.Conta conta,
                                   @PathVariable UUID vinculo,@RequestParam UUID unidade) {
        var c=rotinas.qualidade(conta,vinculo,unidade,"registrar_cq");
        rotinas.acesso(conta,vinculo,"reagentes");
        return db.sql(LOTES+" AND NOT encerrado ORDER BY prazo,nome,codigo,id")
            .params(c.organizacaoId(),unidade).query(Reagente.class).list();
    }

    @GetMapping("/rastreabilidade")
    @Transactional(readOnly=true)
    public Rastreabilidade rastrear(@AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,@RequestParam UUID unidade,@RequestParam UUID reagente) {
        var c=rotinas.qualidade(conta,vinculo,unidade);
        rotinas.acesso(conta,vinculo,"reagentes");
        var lote=db.sql(LOTES+" AND id=?").params(c.organizacaoId(),unidade,reagente)
            .query(Reagente.class).optional().orElseThrow(()->new Falha(NOT_FOUND,"Lote indisponível nesta unidade."));
        // A revisão mais recente define o estado. Uma anulação mantém a trilha sem contar como uso ativo.
        var usos=db.sql("""
            SELECT l.id,l.grupo,r.area,r.nome,r.nivel,r.lote,l.data,l.rodada,l.revisao,l.anulada,p.identidade autor
            FROM (SELECT DISTINCT ON (id) id,grupo,referencia,data,rodada,revisao,anulada,vinculo_id
                  FROM labs.cq_leitura WHERE reagente_id=? ORDER BY id,revisao DESC) l
            JOIN labs.cq_referencia r ON r.id=l.referencia
            JOIN admin.vinculo v ON v.id=l.vinculo_id AND v.organizacao_id=r.organizacao_id
            JOIN admin.pessoa p ON p.id=v.pessoa_id
            WHERE r.organizacao_id=? AND r.unidade_id=?
            ORDER BY l.data DESC,l.rodada,l.grupo,r.nome,r.nivel,l.id
            """).params(reagente,c.organizacaoId(),unidade).query(Uso.class).list();
        return new Rastreabilidade(lote,usos);
    }

    private void validarLote(PortalCliente.Conta conta,PortalCliente.Contexto c,UUID unidade,UUID id,LocalDate data) {
        rotinas.acesso(conta,c.vinculoId(),"reagentes");
        // A mesma ordem de travas em registro individual e conjunto evita circularidade com a edição de lote.
        boolean disponivel=db.sql(LOTES+"""
             AND id=? AND NOT encerrado AND prazo>=? AND (recebimento IS NULL OR recebimento<=?) FOR SHARE
            """).params(c.organizacaoId(),unidade,id,data,data).query(Reagente.class).optional().isPresent();
        exigir(disponivel,"Lote indisponível para esta unidade e data.");
    }

    @PostMapping("/rodadas")
    @Transactional
    public Map<String,UUID> rodada(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                   @RequestParam UUID unidade,@RequestBody Rodada d) {
        var c=rotinas.qualidade(conta,vinculo,unidade,"registrar_cq");
        exigir(d.itens()!=null && !d.itens().isEmpty() && d.itens().size()<=100 && dataValida(d.data())
            && !d.data().isAfter(LocalDate.now()),"Confira data e itens da rodada.");
        if (d.reagente()!=null) validarLote(conta,c,unidade,d.reagente(),d.data());
        var grupo=UUID.randomUUID();
        var refs=referencias(conta,vinculo,unidade);
        Set<UUID> ids=new HashSet<>();
        for (var item:d.itens()) {
            exigir(item!=null && ids.add(item.referencia()),"Item ausente ou repetido.");
        }
        for (var ref:refs) {
            if (ref.conjunto()==null || !ids.contains(ref.id())) continue;
            var esperados=refs.stream().filter(x->ref.conjunto().equals(x.conjunto())).map(Referencia::id).toList();
            exigir(ids.size()==esperados.size() && ids.containsAll(esperados),"Envie somente o conjunto completo.");
            break;
        }
        // Ordem fixa evita travas circulares em rodadas com vários exames.
        refs.stream().filter(r->ids.contains(r.id()) && r.exameId()!=null)
            .map(Referencia::exameId).distinct().sorted()
            .forEach(id->CatalogoCQ.exigirAtivo(catalogo.bloquear(c.organizacaoId(),unidade,id)));
        String loteControle=null;
        for (var item:d.itens()) {
            var r=refs.stream().filter(x->x.id().equals(item.referencia()) && x.area().equals(d.area()))
                .findFirst().orElseThrow(()->new Falha(BAD_REQUEST,"Referência fora da área ou da unidade."));
            if ("coagulacao".equals(r.area())) {
                exigir(loteControle==null || loteControle.equals(r.lote()),"Use um lote por rodada de Coagulação.");
                loteControle=r.lote();
            }
            exigir(!d.data().isBefore(r.inicio()) && (r.fim()==null || !d.data().isAfter(r.fim())),"Confira a vigência das referências.");
            BigDecimal valor=item.valor();
            String outro=null;
            if (item.segunda()!=null) {
                exigir("uroanalise".equals(r.area()) && "intervalo".equals(r.modo()) && "CV (%)".equalsIgnoreCase(r.medida()) && numero(valor) && valor.signum()>=0
                    && numero(item.segunda()) && item.segunda().signum()>=0,"Confira a leitura dupla.");
                outro=texto(d.segundoAutor(),100,true);
                exigir(!outro.equalsIgnoreCase(conta.getUsername()),"Identifique o segundo leitor.");
                double a=valor.doubleValue(), b=item.segunda().doubleValue();
                double cv=a+b==0?0:Math.abs(a-b)/Math.sqrt(2)/((a+b)/2)*100;
                valor=BigDecimal.valueOf(Math.round(cv*100)/100.0);
            }
            validar(r,valor,item.observado());
            gravar(vinculo,r,UUID.randomUUID(),null,
                new Entrada(d.data(),d.rodada(),valor,item.observado(),d.nota()),"",null,null,
                new ContextoRodada(grupo,d.reagente(),item.segunda()==null?null:item.valor(),item.segunda(),outro,null));
        }
        return Map.of("grupo",grupo);
    }

    @GetMapping("/importacoes")
    public List<ImportacoesCQ.Execucao> importacoes(@AuthenticationPrincipal PortalCliente.Conta conta,
            @PathVariable UUID vinculo,@RequestParam UUID unidade,@RequestParam String area) {
        var c=rotinas.qualidade(conta,vinculo,unidade);
        exigir(AREAS.contains(area),"Confira a área.");
        return importacoes.listar(c.organizacaoId(),unidade,area);
    }

    @PostMapping("/registros")
    @Transactional
    public ResponseEntity<?> incluir(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                      @RequestParam UUID unidade,@RequestBody Lote lote) {
        boolean importar=lote.arquivo()!=null || (lote.linhas()!=null && lote.linhas().size()>1);
        var c=rotinas.qualidade(conta,vinculo,unidade,importar?"importar_cq":"registrar_cq");
        var r=buscar(conta,vinculo,unidade,lote.referencia());
        exigir(r.conjunto()==null,"Registre o conjunto em rodada conjunta.");
        exigir(lote.linhas()!=null && !lote.linhas().isEmpty() && lote.linhas().size()<=500,"Envie entre 1 e 500 linhas.");
        if (lote.reagente()!=null) {
            exigir(!importar,"O vínculo de reagente exige uma medição individual ou rodada conjunta.");
            var linha=lote.linhas().getFirst();
            exigir(linha!=null && dataValida(linha.data()),"Confira a data da medição.");
            validarLote(conta,c,unidade,lote.reagente(),linha.data());
        }
        if (r.exameId()!=null) CatalogoCQ.exigirAtivo(catalogo.bloquear(c.organizacaoId(),unidade,r.exameId()));
        if (importar) return importacoes.executar(vinculo,lote,(linha,id)->incluirLinha(vinculo,r,linha,id,null));
        incluirLinha(vinculo,r,lote.linhas().getFirst(),null,lote.reagente());
        return ResponseEntity.ok(Map.of("incluidos",1));
    }

    UUID incorporar(UUID org,UUID unidade,UUID vinculo,Referencia r,Entrada linha) {
        if (r.exameId()!=null) CatalogoCQ.exigirAtivo(catalogo.bloquear(org,unidade,r.exameId()));
        return incluirLinha(vinculo,r,linha,null,null);
    }

    UUID incorporarComGrupo(UUID org,UUID unidade,UUID vinculo,Referencia r,Entrada linha,UUID grupo) {
        if (r.exameId()!=null) CatalogoCQ.exigirAtivo(catalogo.bloquear(org,unidade,r.exameId()));
        conferirLinha(r,linha);
        var id=UUID.randomUUID();
        gravar(vinculo,r,id,null,linha,"",null,null,new ContextoRodada(grupo,null,null,null,null,null));
        return id;
    }

    private UUID incluirLinha(UUID vinculo,Referencia r,Entrada l,UUID importacao,UUID reagente) {
        conferirLinha(r,l);
        var id=UUID.randomUUID();
        gravar(vinculo,r,id,null,l,"",null,null,new ContextoRodada(null,reagente,null,null,null,importacao));
        return id;
    }

    static void conferirLinha(Referencia r,Entrada l) {
        exigir(l!=null && dataValida(l.data()) && !l.data().isBefore(r.inicio()) && (r.fim()==null || !l.data().isAfter(r.fim()))
            && !l.data().isAfter(LocalDate.now()),"A data deve pertencer à vigência e não pode ser futura.");
        validar(r,l.valor(),l.observado());
        texto(l.rodada(),48,true);
        texto(l.nota(),240,false);
    }

    private static final String LEITURAS="""
        SELECT l.referencia,l.id,l.revisao,l.data,l.rodada,l.valor,l.observado,l.nota,l.motivo,l.pos_data,l.pos_valor,
               p.identidade autor,l.instante,l.grupo,l.reagente_id,rg.codigo lote_reagente,l.primeira_leitura,l.segunda_leitura,l.segundo_autor,
               l.sinais_gravados,l.anulada,l.importacao_id,coalesce(l.cv_limite,base.limite) cv_limite,l.repeticao,l.origem_caso,CASE WHEN l.pos_valor IS NULL THEN NULL WHEN base.alvo=0 THEN 0.0
                 ELSE abs(l.pos_valor::float8-base.alvo::float8)/abs(base.alvo::float8)*100 END pos_cv
        FROM labs.cq_leitura l JOIN labs.cq_referencia base ON base.id=l.referencia
        LEFT JOIN labs.registro rg ON rg.id=l.reagente_id AND rg.rotina='reagentes'
          AND rg.organizacao_id=base.organizacao_id AND rg.unidade_id=base.unidade_id
        JOIN admin.vinculo v ON v.id=l.vinculo_id JOIN admin.pessoa p ON p.id=v.pessoa_id
        """;
    private static final String POR_REFERENCIA=LEITURAS+" WHERE l.referencia=?";

    private static double variacao(Referencia r,BigDecimal valor) {
        double alvo=r.alvo().doubleValue();
        return alvo==0?0:Math.abs(valor.doubleValue()-alvo)/Math.abs(alvo)*100;
    }
    private static boolean pendente(Referencia r,Registro registro) {
        return r.modo().equals("desvio") && registro.cvLimite()!=null && registro.posData()==null
            && variacao(r,registro.valor())>registro.cvLimite().doubleValue();
    }

    private Registro vigente(Referencia r,UUID empresa,UUID unidade,UUID id,int revisao) {
        if (r.exameId()!=null) catalogo.bloquear(empresa,unidade,r.exameId());
        var antes=db.sql(POR_REFERENCIA+" AND l.id=? ORDER BY l.revisao DESC LIMIT 1")
            .params(r.id(),id).query(Registro.class).optional().orElseThrow(()->new Falha(NOT_FOUND,"Registro indisponível."));
        if (antes.anulada()) throw new Falha(CONFLICT,"Medição já anulada. Consulte o histórico.");
        if (revisao!=antes.revisao()) throw new Falha(CONFLICT,"Registro alterado. Atualize para continuar.");
        return antes;
    }

    @PostMapping("/anulacoes")
    @Transactional
    public Map<String,Integer> anular(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                      @RequestParam UUID unidade,@RequestBody Anulacao d) {
        var c=rotinas.qualidade(conta,vinculo,unidade,"anular_cq");
        var r=buscar(conta,vinculo,unidade,d.referencia());
        exigir(d.confirmar(),"Confirme a anulação da medição.");
        String motivo=texto(d.motivo(),240,true);
        var antes=vigente(r,c.organizacaoId(),unidade,d.id(),d.revisao());
        exigir(antes.grupo()==null,"Uma rodada conjunta não admite anulação parcial.");
        gravarAnulacao(vinculo,antes,motivo);
        if(r.materialId()!=null) reavaliarSeguintes(vinculo,antes.id(),r.id());
        return Map.of("revisao",d.revisao()+1);
    }

    record RevisaoItem(UUID id,int revisao) {}
    record AnulacaoRodada(UUID grupo,List<RevisaoItem> itens,String motivo,boolean confirmar) {}

    private List<Registro> itensRodada(UUID empresa,UUID unidade,UUID grupo) {
        var itens=db.sql(LEITURAS+"""
            JOIN (
                SELECT id,max(revisao) revisao FROM labs.cq_leitura WHERE grupo=? GROUP BY id
            ) atual ON atual.id=l.id AND atual.revisao=l.revisao
            WHERE base.organizacao_id=? AND base.unidade_id=? AND l.grupo=?
            ORDER BY l.id
            """).params(grupo,empresa,unidade,grupo).query(Registro.class).list();
        if (itens.isEmpty()) throw new Falha(NOT_FOUND,"Rodada indisponível nesta unidade.");
        return itens;
    }

    @GetMapping("/rodada")
    public List<Registro> rodadaAtual(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
            @RequestParam UUID unidade,@RequestParam UUID grupo) {
        var c=rotinas.qualidade(conta,vinculo,unidade);
        return itensRodada(c.organizacaoId(),unidade,grupo);
    }

    @PostMapping("/anulacoes-rodada")
    @Transactional
    public Map<String,Integer> anularRodada(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                          @RequestParam UUID unidade,@RequestBody AnulacaoRodada d) {
        var c=rotinas.qualidade(conta,vinculo,unidade,"anular_cq");
        exigir(d.grupo()!=null && d.confirmar(),"Confirme a anulação da rodada conjunta.");
        String motivo=texto(d.motivo(),240,true);
        exigir(d.itens()!=null && !d.itens().isEmpty() && d.itens().size()<=100
            && d.itens().stream().allMatch(i->i!=null && i.id()!=null && i.revisao()>0),
            "Confira as medições da rodada.");
        // Compartilha a ordem das travas da inclusão conjunta e da revisão de Bioquímica.
        db.sql("""
            SELECT DISTINCT r.exame_id FROM labs.cq_referencia r JOIN labs.cq_leitura l ON l.referencia=r.id
            WHERE r.organizacao_id=? AND r.unidade_id=? AND l.grupo=? AND r.exame_id IS NOT NULL ORDER BY r.exame_id
            """).params(c.organizacaoId(),unidade,d.grupo()).query(UUID.class).list()
            .forEach(id->catalogo.bloquear(c.organizacaoId(),unidade,id));
        var atuais=itensRodada(c.organizacaoId(),unidade,d.grupo());
        var esperados=atuais.stream().map(a->new RevisaoItem(a.id(),a.revisao())).toList();
        if (atuais.stream().anyMatch(Registro::anulada) || esperados.size()!=d.itens().size()
                || !new HashSet<>(esperados).equals(new HashSet<>(d.itens())))
            throw new Falha(CONFLICT,"A rodada mudou ou já foi anulada. Abra a rodada novamente.");
        for (var item:atuais) gravarAnulacao(vinculo,item,motivo);
        for (var item:atuais) reavaliarSeguintes(vinculo,item.id(),item.referencia());
        return Map.of("anuladas",atuais.size());
    }

    private void gravarAnulacao(UUID vinculo,Registro registro,String motivo) {
        db.sql("""
            INSERT INTO labs.cq_leitura(id,revisao,referencia,data,rodada,valor,observado,nota,motivo,pos_data,
                pos_valor,vinculo_id,grupo,reagente_id,primeira_leitura,segunda_leitura,segundo_autor,
                sinais_gravados,importacao_id,anulada,instante,cv_limite,repeticao,origem_caso)
            SELECT id,revisao+1,referencia,data,rodada,valor,observado,nota,?,pos_data,
                pos_valor,?,grupo,reagente_id,primeira_leitura,segunda_leitura,segundo_autor,sinais_gravados,importacao_id,true,transaction_timestamp(),cv_limite,repeticao,origem_caso
            FROM labs.cq_leitura WHERE id=? AND revisao=? AND referencia=?
            """).params(motivo,vinculo,registro.id(),registro.revisao(),registro.referencia()).update();
    }

    @PostMapping("/revisoes")
    @Transactional
    public Map<String,Integer> alterar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                       @RequestParam UUID unidade,@RequestBody Alteracao d) {
        boolean pos=d.posData()!=null || d.posValor()!=null;
        var c=rotinas.qualidade(conta,vinculo,unidade,pos?"registrar_cq":"corrigir_cq");
        var r=buscar(conta,vinculo,unidade,d.referencia());
        var antes=vigente(r,c.organizacaoId(),unidade,d.id(),d.revisao());
        exigir(antes.segundaLeitura()==null,"Preserve a dupla leitura. Registre uma nova rodada para corrigir.");
        if (pos) exigir(pendente(r,antes) && antes.valor()!=null && numero(d.posValor()) && dataValida(d.posData())
            && !d.posData().isBefore(antes.data()) && !d.posData().isAfter(LocalDate.now())
            && d.valor()==null && d.observado()==null,"Confira a data e o valor pós-calibração.");
        else validar(r,d.valor(),d.observado());
        var linha=new Entrada(antes.data(),antes.rodada(),pos?antes.valor():d.valor(),
            pos?antes.observado():d.observado(),pos?antes.nota():d.nota(),pos?antes.cvLimite():d.cvLimite(),null,null);
        boolean manter=antes.posData()!=null && antes.valor().compareTo(linha.valor())==0;
        gravar(vinculo,r,antes.id(),antes,linha,texto(d.motivo(),240,true),
            pos?d.posData():manter?antes.posData():null,pos?d.posValor():manter?antes.posValor():null,
            new ContextoRodada(antes.grupo(),antes.reagenteId(),null,null,null,antes.importacaoId()));
        return Map.of("revisao",antes.revisao()+1);
    }

    @GetMapping("/registros")
    public Serie serie(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                       @RequestParam UUID unidade,@RequestParam UUID referencia,
                       @RequestParam(required=false) LocalDate inicio,@RequestParam(required=false) LocalDate fim) {
        exigir(inicio==null || fim==null || !fim.isBefore(inicio),"Período inválido.");
        var r=buscar(conta,vinculo,unidade,referencia);
        var registros=db.sql(POR_REFERENCIA+" ORDER BY l.data,l.instante,l.id,l.revisao")
            .param(r.id()).query(Registro.class).list();
        return calcular(r,registros,inicio,fim);
    }

    record Resumo(UUID referencia,Registro atual,List<String> sinais,Double variacao,boolean pendente,String posStatus) {}

    @GetMapping("/historico")
    public List<Resumo> historico(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                  @RequestParam UUID unidade,@RequestParam String area,
                                  @RequestParam(required=false) LocalDate inicio,@RequestParam(required=false) LocalDate fim) {
        exigir(AREAS.contains(area) && (inicio==null || fim==null || !fim.isBefore(inicio)),"Confira área e período.");
        var c=rotinas.qualidade(conta,vinculo,unidade);
        var refs=referencias(conta,vinculo,unidade);
        Map<UUID,List<Registro>> series=new HashMap<>();
        db.sql(LEITURAS+"""
            JOIN labs.cq_referencia r ON r.id=l.referencia
            WHERE r.organizacao_id=? AND r.unidade_id=? AND r.area=?
            ORDER BY l.data,l.instante,l.id,l.revisao
            """).params(c.organizacaoId(),unidade,area).query(Registro.class).list()
            .forEach(l->series.computeIfAbsent(l.referencia(),k->new ArrayList<>()).add(l));
        var historico=new ArrayList<Resumo>();
        for (var r:refs) {
            if (!series.containsKey(r.id())) continue;
            for (var x:calcular(r,series.get(r.id()),inicio,fim).resultados())
                historico.add(new Resumo(r.id(),x.atual(),x.sinais(),x.variacao(),x.pendente(),x.posStatus()));
        }
        historico.sort(Comparator.comparing((Resumo x)->x.atual().data()).reversed()
            .thenComparing(x->x.atual().rodada()).thenComparing(x->x.atual().grupo(),Comparator.nullsLast(Comparator.naturalOrder())));
        return historico;
    }

    // Preserva a ordem de inclusão e a reconstrução pré-V015. Só carrega séries com pontos na janela.
    Map<Referencia,List<Resultado>> seriesZ(PortalCliente.Conta conta,UUID vinculo,UUID unidade,
                                            String area,LocalDate inicio,LocalDate fim) {
        var c=rotinas.qualidade(conta,vinculo,unidade);
        var refs=referencias(conta,vinculo,unidade);
        Map<UUID,List<Registro>> series=new HashMap<>();
        db.sql(LEITURAS+"""
            WHERE base.organizacao_id=? AND base.unidade_id=? AND base.modo='desvio'
              AND (?::text IS NULL OR base.area=?)
              AND EXISTS(SELECT FROM labs.cq_leitura x WHERE x.referencia=base.id AND x.data BETWEEN ? AND ?)
              AND l.data<=?
            ORDER BY l.data,l.instante,l.id,l.revisao
            """).params(c.organizacaoId(),unidade,area,area,inicio,fim,fim).query(Registro.class).list()
            .forEach(l->series.computeIfAbsent(l.referencia(),k->new ArrayList<>()).add(l));
        Map<Referencia,List<Resultado>> saida=new LinkedHashMap<>();
        for (var r:refs) if (series.containsKey(r.id())) {
            var linhas=calcular(r,series.get(r.id()),inicio,fim).resultados();
            if (!linhas.isEmpty()) saida.put(r,linhas);
        }
        return saida;
    }

    private static Serie calcular(Referencia r,List<Registro> registros,LocalDate inicio,LocalDate fim) {
        Map<UUID,List<Registro>> grupos=new LinkedHashMap<>();
        registros.forEach(l->grupos.computeIfAbsent(l.id(),k->new ArrayList<>()).add(l));
        var linhas=new ArrayList<Resultado>();
        var anuladas=new ArrayList<Anulada>();
        var valores=new ArrayList<Double>();
        var zs=new ArrayList<Double>();
        for (var versoes:grupos.values()) {
            versoes.sort(Comparator.comparingInt(Registro::revisao));
            var l=versoes.getLast();
            if (l.anulada()) {
                // As decisões antigas de Bioquímica continuam na linha de base reconstruída.
                if (r.exameId()!=null && "desvio".equals(r.modo()))
                    versoes.reversed().stream().filter(v->!v.anulada() && v.sinaisGravados()==null)
                        .findFirst().ifPresent(v->zs.add(z(r,v.valor())));
                if ((inicio==null || !l.data().isBefore(inicio)) && (fim==null || !l.data().isAfter(fim)))
                    anuladas.add(new Anulada(l,versoes));
                continue;
            }
            var sinais=new ArrayList<String>();
            Double z=null,variacao=null;
            switch(r.modo()) {
                case "desvio" -> {
                    z=z(r,l.valor());
                    variacao=variacao(r,l.valor());
                    // A série anterior à V015 mantém a última revisão antiga de cada ponto.
                    // Novos lançamentos e correções não entram nessa reconstrução.
                    var legado=versoes.reversed().stream().filter(v->v.sinaisGravados()==null).findFirst();
                    legado.ifPresent(v->zs.add(z(r,v.valor())));
                    if (l.sinaisGravados()==null) sinais.addAll(sinais(zs));
                    else if (!l.sinaisGravados().isEmpty()) sinais.addAll(List.of(l.sinaisGravados().split(",")));
                }
                case "intervalo" -> {
                    if (l.valor().compareTo(r.minimo())<0 || l.valor().compareTo(r.maximo())>0) sinais.add("Fora da faixa");
                }
                case "percentual" -> {
                    if (l.valor().subtract(r.alvo()).abs().movePointRight(2).compareTo(r.alvo().multiply(r.percentual()))>0)
                        sinais.add("Fora da tolerância");
                }
                case "texto" -> { if (!l.observado().equalsIgnoreCase(r.esperado())) sinais.add("Divergência"); }
            }
            if ((inicio!=null && l.data().isBefore(inicio)) || (fim!=null && l.data().isAfter(fim))) continue;
            if (l.valor()!=null) valores.add(l.valor().doubleValue());
            boolean alerta=sinais.equals(List.of("1-2s"));
            String status=sinais.isEmpty()?"Sem sinal":alerta?"Alerta":"Com sinal";
            String decisao=z==null?null:sinais.isEmpty()?"APROVADO":alerta?"ALERTA":"REPROVADO";
            String pos=l.posCv()==null || l.cvLimite()==null?null:l.posCv()<=l.cvLimite().doubleValue()?"APROVADO":"REPROVADO";
            linhas.add(new Resultado(l,versoes,z,variacao,pendente(r,l),status,sinais,decisao,pos));
        }
        double media=valores.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double soma=valores.stream().mapToDouble(x->(x-media)*(x-media)).sum();
        return new Serie(linhas,valores.isEmpty()?null:media,valores.size()<2?null:Math.sqrt(soma/(valores.size()-1)),anuladas);
    }

    // Mesma ordem e fronteiras estritas de WestgardEngine na revisão 2d593c1.
    static List<String> sinais(List<Double> zs) {
        var regras=new ArrayList<String>();
        double z=zs.getLast();
        if (Math.abs(z)>2) {
            regras.add("1-2s");
            if (Math.abs(z)>3) regras.add("1-3s");
            if (zs.size()>1) {
                double anterior=zs.get(zs.size()-2);
                if (z*anterior>0 && Math.abs(anterior)>2) regras.add("2-2s");
                if (Math.abs(z-anterior)>4) regras.add("R-4s");
            }
        }
        if (sequencia(zs,4,1)) regras.add("4-1s");
        if (sequencia(zs,10,0)) regras.add("10x");
        return regras;
    }
    private static boolean sequencia(List<Double> zs,int tamanho,int limite) {
        if (zs.size()<tamanho) return false;
        double sinal=Math.signum(zs.getLast());
        return zs.subList(zs.size()-tamanho,zs.size()).stream().allMatch(z->z*sinal>limite);
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> falha(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<Map<String,String>> duplicado() {
        return ResponseEntity.status(CONFLICT).body(Map.of("erro","Referência, rodada ou revisão duplicada. Nenhuma alteração salva."));
    }
}
