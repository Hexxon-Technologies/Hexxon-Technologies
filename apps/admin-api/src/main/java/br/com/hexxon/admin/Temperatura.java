package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import static br.com.hexxon.admin.RotinasLabs.texto;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/portal/api/contextos/{vinculo}/produtos/labs/temperatura")
class Temperatura {
    private static final Set<String> CATEGORIAS=Set.of("GELADEIRA","FREEZER","ESTUFA","BANHO_MARIA","AMBIENTE","OUTRO");
    private static final Set<String> AREAS=Set.of("GERAL","BIOQUIMICA","HEMATOLOGIA","IMUNOLOGIA",
        "MICROBIOLOGIA","COAGULACAO","UROANALISE","PARASITOLOGIA","COLETA","ESTOQUE");
    private static final Set<String> FREQUENCIAS=Set.of("DIARIO_1X","DIARIO_2X","DIARIO_3X","SEMANAL");
    private static final Set<String> PERIODOS=Set.of("UNICO","MANHA","TARDE","NOITE");
    private static final Set<String> TIPOS_FOTO=Set.of("image/jpeg","image/png","image/webp");
    private static final int MAX_FOTO_BYTES=3*1024*1024;
    private static final DateTimeFormatter DATA_FMT=DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter HORA_FMT=DateTimeFormatter.ofPattern("HH:mm");

    private final RotinasLabs rotinas;
    private final JdbcClient db;
    private final Institucional institucional;

    Temperatura(RotinasLabs rotinas,JdbcClient db,Institucional institucional) {
        this.rotinas=rotinas;
        this.db=db;
        this.institucional=institucional;
    }

    record Ponto(UUID id,String codigo,String nome,String categoria,String area,
                 BigDecimal minTemp,BigDecimal maxTemp,BigDecimal minUmidade,BigDecimal maxUmidade,
                 String termometro,String certificado,LocalDate validadeCalibracao,String frequencia,
                 boolean ativo,String observacoes,long revisao) {}

    record Medicao(UUID id,UUID pontoId,String pontoNome,String pontoCodigo,String pontoCategoria,String pontoArea,
                   LocalDate data,LocalTime hora,String periodo,BigDecimal tempMin,BigDecimal tempMax,
                   BigDecimal tempAtual,BigDecimal tempMinIn,BigDecimal tempMaxIn,BigDecimal umidade,
                   String situacao,String acaoCorretiva,String observacoes,boolean temFotoMax,String fotoMaxNome,
                   boolean temFotoMin,String fotoMinNome,long revisao,boolean anulada,String motivoAnulacao,
                   String autor,OffsetDateTime criadoEm) {}

    record Evento(long revisao,String acao,String autor,String motivo,OffsetDateTime instante,
                  LocalDate data,LocalTime hora,String periodo,BigDecimal tempMin,BigDecimal tempMax,
                  BigDecimal tempAtual,BigDecimal umidade,String situacao,String acaoCorretiva,String observacoes,boolean assistida) {}

    record Resumo(LocalDate hoje,int totalPontos,int pontosAtivos,long registrosHoje,
                  List<PortalProdutos.Ponto> pendentesHoje,long naoConformesHoje,long naoConformesMes,
                  long calibracoesVencendo,List<PortalProdutos.Dia> semana,List<PortalProdutos.Recente> recentes) {}

    record Painel(List<RotinasLabs.Unidade> unidades,UUID unidade,LocalDate hoje,
                  List<Ponto> pontos,Resumo resumo,boolean podeAnular) {}

    record PedidoPonto(String acao,UUID envio,UUID unidade,UUID id,Long revisao,String codigo,String nome,
                       String categoria,String area,BigDecimal minTemp,BigDecimal maxTemp,
                       BigDecimal minUmidade,BigDecimal maxUmidade,String termometro,String certificado,
                       LocalDate validadeCalibracao,String frequencia,String observacoes) {}

    record FotoEntrada(String nome,String tipo,String base64) {}

    record PedidoMedicao(String acao,UUID envio,UUID unidade,UUID id,Long revisao,UUID pontoId,
                         LocalDate data,LocalTime hora,String periodo,BigDecimal tempMin,BigDecimal tempMax,
                         BigDecimal tempAtual,BigDecimal tempMinIn,BigDecimal tempMaxIn,BigDecimal umidade,
                         String acaoCorretiva,String observacoes,FotoEntrada fotoMax,FotoEntrada fotoMin,
                         Boolean removerFotoMax,Boolean removerFotoMin,String motivo,UUID leituraMax,UUID leituraMin) {}

    private record FotoValidada(String tipo,String nome,byte[] dados) {}

    private static void exigir(boolean ok,String mensagem) {
        if (!ok) throw new Falha(BAD_REQUEST,mensagem);
    }

    private static String opcional(String valor,int limite) {
        return valor==null || valor.isBlank() ? "" : texto(valor,limite);
    }

    private static boolean decimalValido(BigDecimal n,double min,double max) {
        if (n==null) return false;
        return n.scale()<=2 && n.doubleValue()>=min && n.doubleValue()<=max;
    }

    private static void validarData(LocalDate data,boolean permitirFuturo) {
        if (data==null) return;
        exigir(data.getYear()>=1900 && data.getYear()<=9999,"Confira a data informada.");
        if (!permitirFuturo) exigir(!data.isAfter(LocalDate.now()),"Não use datas futuras na medição.");
    }

    static String avaliarSituacao(Ponto p,BigDecimal tempMin,BigDecimal tempMax,BigDecimal umidade) {
        if (tempMin==null || tempMax==null) return "NAO_CONFORME";
        if (tempMin.compareTo(p.minTemp())<0 || tempMax.compareTo(p.maxTemp())>0) return "NAO_CONFORME";
        if (umidade!=null) {
            if (p.minUmidade()!=null && umidade.compareTo(p.minUmidade())<0) return "NAO_CONFORME";
            if (p.maxUmidade()!=null && umidade.compareTo(p.maxUmidade())>0) return "NAO_CONFORME";
        }
        return "CONFORME";
    }

    private static FotoValidada validarFoto(FotoEntrada foto) {
        if (foto==null) return null;
        String tipo=texto(foto.tipo(),32).toLowerCase(Locale.ROOT);
        exigir(TIPOS_FOTO.contains(tipo),"Envie imagens nos formatos JPEG, PNG ou WebP.");
        String nome=opcional(foto.nome(),160);
        if (nome.isEmpty()) nome="foto."+tipo.substring(tipo.indexOf('/')+1);
        exigir(foto.base64()!=null && !foto.base64().isBlank(),"Foto vazia.");
        String b64=foto.base64().strip();
        int comma=b64.indexOf(',');
        if (comma>=0) b64=b64.substring(comma+1);
        exigir(b64.length()<=MAX_FOTO_BYTES*2,"A imagem excede o limite de 3 MB.");
        byte[] bytes;
        try {
            bytes=Base64.getDecoder().decode(b64);
        } catch (IllegalArgumentException e) {
            throw new Falha(BAD_REQUEST,"Imagem inválida.");
        }
        exigir(bytes.length>=12 && bytes.length<=MAX_FOTO_BYTES,"A imagem deve ter até 3 MB.");
        boolean valido=switch (tipo) {
            case "image/jpeg" -> (bytes[0]&0xFF)==0xFF && (bytes[1]&0xFF)==0xD8 && (bytes[2]&0xFF)==0xFF;
            case "image/png" -> (bytes[0]&0xFF)==0x89 && bytes[1]=='P' && bytes[2]=='N' && bytes[3]=='G'
                && bytes[4]==0x0D && bytes[5]==0x0A && bytes[6]==0x1A && bytes[7]==0x0A;
            case "image/webp" -> bytes[0]=='R' && bytes[1]=='I' && bytes[2]=='F' && bytes[3]=='F'
                && bytes[8]=='W' && bytes[9]=='E' && bytes[10]=='B' && bytes[11]=='P';
            default -> false;
        };
        exigir(valido,"O arquivo não corresponde ao formato de imagem declarado.");
        return new FotoValidada(tipo,nome,bytes);
    }

    private UUID resolverUnidade(PortalCliente.Contexto c,UUID unidade) {
        var permitidas=rotinas.unidades(c);
        if (unidade==null && !permitidas.isEmpty()) unidade=permitidas.get(0).id();
        rotinas.validarUnidade(permitidas,unidade);
        return unidade;
    }

    private List<Ponto> buscarPontos(UUID org,UUID unidade) {
        return db.sql("""
            SELECT id,codigo,nome,categoria,area,min_temp,max_temp,min_umidade,max_umidade,
                   termometro,certificado,validade_calibracao,frequencia,ativo,observacoes,revisao
            FROM labs.temperatura_ponto
            WHERE organizacao_id=? AND unidade_id=?
            ORDER BY ativo DESC,nome,codigo,id
            """).params(org,unidade).query(Ponto.class).list();
    }

    private Ponto buscarPonto(UUID org,UUID unidade,UUID id,boolean bloquear) {
        String sql="""
            SELECT id,codigo,nome,categoria,area,min_temp,max_temp,min_umidade,max_umidade,
                   termometro,certificado,validade_calibracao,frequencia,ativo,observacoes,revisao
            FROM labs.temperatura_ponto
            WHERE organizacao_id=? AND unidade_id=? AND id=?
            """+(bloquear?" FOR UPDATE":"");
        return db.sql(sql).params(org,unidade,id).query(Ponto.class).optional()
            .orElseThrow(()->new Falha(NOT_FOUND,"Ponto de monitoramento indisponível nesta unidade."));
    }

    Resumo calcularResumo(UUID org,UUID unidade,List<Ponto> pontos) {
        LocalDate hoje=LocalDate.now();
        YearMonth mes=YearMonth.from(hoje);
        int ativos=(int)pontos.stream().filter(Ponto::ativo).count();
        long calibracoes=pontos.stream().filter(p->p.ativo() && p.validadeCalibracao()!=null
            && !p.validadeCalibracao().isAfter(hoje.plusDays(30))).count();

        var pendentes=db.sql("""
            SELECT p.id,p.nome,p.codigo FROM labs.temperatura_ponto p
            WHERE p.organizacao_id=? AND p.unidade_id=? AND p.ativo
              AND NOT EXISTS (
                SELECT FROM labs.temperatura_medicao m
                WHERE m.organizacao_id=p.organizacao_id AND m.unidade_id=p.unidade_id
                  AND m.ponto_id=p.id AND m.data=? AND NOT m.anulada
              )
            ORDER BY p.nome,p.codigo
            """).params(org,unidade,hoje).query(PortalProdutos.Ponto.class).list();

        record ContagemHoje(long total,long naoConformes) {}
        var ch=db.sql("""
            SELECT count(*) AS total,
                   count(*) FILTER (WHERE situacao='NAO_CONFORME') AS nao_conformes
            FROM labs.temperatura_medicao
            WHERE organizacao_id=? AND unidade_id=? AND data=? AND NOT anulada
            """).params(org,unidade,hoje).query(ContagemHoje.class).single();

        long ncMes=db.sql("""
            SELECT count(*) FROM labs.temperatura_medicao
            WHERE organizacao_id=? AND unidade_id=? AND data BETWEEN ? AND ? AND NOT anulada AND situacao='NAO_CONFORME'
            """).params(org,unidade,mes.atDay(1),mes.atEndOfMonth()).query(Long.class).single();

        var semana=db.sql("""
            SELECT d::date AS data,coalesce(count(m.id),0) AS total
            FROM generate_series(?::date,?::date,interval '1 day') d
            LEFT JOIN labs.temperatura_medicao m
              ON m.organizacao_id=? AND m.unidade_id=? AND m.data=d::date AND NOT m.anulada
            GROUP BY d ORDER BY d
            """).params(hoje.minusDays(6),hoje,org,unidade).query(PortalProdutos.Dia.class).list();

        var recentes=db.sql("""
            SELECT p.nome AS ponto,m.hora,pe.identidade AS responsavel
            FROM labs.temperatura_medicao m
            JOIN labs.temperatura_ponto p ON p.id=m.ponto_id
            JOIN admin.vinculo v ON v.id=m.vinculo_id
            JOIN admin.pessoa pe ON pe.id=v.pessoa_id
            WHERE m.organizacao_id=? AND m.unidade_id=? AND m.data=? AND NOT m.anulada
            ORDER BY m.hora DESC,m.criado_em DESC LIMIT 8
            """).params(org,unidade,hoje).query(PortalProdutos.Recente.class).list();

        return new Resumo(hoje,pontos.size(),ativos,ch.total(),pendentes,ch.naoConformes(),ncMes,
            calibracoes,semana,recentes);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    PortalProdutos.Resumo resumoPainel(PortalCliente.Contexto c) {
        var permitidas=rotinas.unidades(c);
        if (permitidas.isEmpty()) return null;
        UUID unidade=permitidas.get(0).id();
        var pontos=buscarPontos(c.organizacaoId(),unidade);
        var r=calcularResumo(c.organizacaoId(),unidade,pontos);
        return new PortalProdutos.Resumo(r.hoje(),r.pontosAtivos(),r.pendentesHoje(),r.semana(),r.recentes(),
            r.naoConformesMes(),r.calibracoesVencendo());
    }

    @GetMapping("/pontos")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Painel listarPontos(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                               @RequestParam(required=false) UUID unidade) {
        var c=rotinas.acesso(conta,vinculo,"temperatura");
        var unidades=rotinas.unidades(c);
        if (unidade==null && !unidades.isEmpty()) unidade=unidades.get(0).id();
        rotinas.validarUnidade(unidades,unidade);
        var pontos=buscarPontos(c.organizacaoId(),unidade);
        var resumo=calcularResumo(c.organizacaoId(),unidade,pontos);
        return new Painel(unidades,unidade,LocalDate.now(),pontos,resumo,"administrador".equals(c.papel()));
    }

    @PostMapping("/pontos")
    @Transactional
    public ResponseEntity<Map<String,UUID>> salvarPonto(@AuthenticationPrincipal PortalCliente.Conta conta,
                                                        @PathVariable UUID vinculo,@RequestBody PedidoPonto d) {
        var c=rotinas.acesso(conta,vinculo,"temperatura");
        UUID unidade=resolverUnidade(c,d.unidade());
        String acao=texto(d.acao(),12);
        boolean criar="criar".equals(acao);
        boolean editar="editar".equals(acao);
        boolean inativar="inativar".equals(acao);
        boolean reativar="reativar".equals(acao);
        exigir(criar || editar || inativar || reativar,"Ação desconhecida para o ponto.");
        exigir(d.envio()!=null || !criar,"Informe o identificador de envio.");
        if (criar) {
            exigir(d.id()==null && d.revisao()==null,"Confira o novo ponto.");
        } else {
            exigir(d.id()!=null && d.revisao()!=null,"Informe o ponto e a revisão.");
        }

        if (inativar || reativar) {
            var atual=buscarPonto(c.organizacaoId(),unidade,d.id(),true);
            if (d.revisao()!=atual.revisao())
                throw new Falha(CONFLICT,"O ponto foi alterado. Atualize a lista antes de continuar.");
            exigir(atual.ativo()==inativar,"O ponto já está nesta situação.");
            db.sql("""
                UPDATE labs.temperatura_ponto SET ativo=?,revisao=revisao+1,atualizado_em=clock_timestamp()
                WHERE organizacao_id=? AND unidade_id=? AND id=?
                """).params(reativar,c.organizacaoId(),unidade,atual.id()).update();
            return ResponseEntity.ok(Map.of("id",atual.id()));
        }

        String nome=texto(d.nome(),100);
        String codigo=texto(d.codigo(),50).toUpperCase(Locale.ROOT);
        exigir(codigo.matches("[A-Z0-9][A-Z0-9._-]{0,49}"),"Use letras, números, ponto, traço ou sublinhado no código.");
        String categoria=texto(d.categoria(),24).toUpperCase(Locale.ROOT);
        exigir(CATEGORIAS.contains(categoria),"Categoria inválida.");
        String area=d.area()==null || d.area().isBlank() ? "GERAL" : texto(d.area(),40).toUpperCase(Locale.ROOT);
        exigir(AREAS.contains(area),"Área inválida.");
        exigir(decimalValido(d.minTemp(),-999.99,999.99) && decimalValido(d.maxTemp(),-999.99,999.99)
            && d.minTemp().compareTo(d.maxTemp())<=0,"Confira a faixa de temperatura aceitável.");
        boolean temUmidade=d.minUmidade()!=null || d.maxUmidade()!=null;
        if (temUmidade) {
            exigir(decimalValido(d.minUmidade(),0,100) && decimalValido(d.maxUmidade(),0,100)
                && d.minUmidade().compareTo(d.maxUmidade())<=0,"Informe mínima e máxima de umidade entre 0 e 100%.");
        }
        String frequencia=d.frequencia()==null || d.frequencia().isBlank()
            ? "DIARIO_1X" : texto(d.frequencia(),20).toUpperCase(Locale.ROOT);
        exigir(FREQUENCIAS.contains(frequencia),"Frequência inválida.");
        validarData(d.validadeCalibracao(),true);
        String termometro=opcional(d.termometro(),100);
        String certificado=opcional(d.certificado(),100);
        String observacoes=opcional(d.observacoes(),500);

        UUID id=criar ? UUID.randomUUID() : d.id();
        db.sql("SELECT pg_advisory_xact_lock(hashtextextended(?::text || ':temp:' || upper(?), 0))")
            .params(unidade,codigo).query((rs,n)->true).single();
        if (db.sql("""
            SELECT EXISTS (SELECT FROM labs.temperatura_ponto
            WHERE organizacao_id=? AND unidade_id=? AND upper(codigo)=upper(?) AND id<>?)
            """).params(c.organizacaoId(),unidade,codigo,id).query(Boolean.class).single()) {
            throw new Falha(CONFLICT,"Já existe um ponto com este código nesta unidade.");
        }

        if (criar) {
            db.sql("""
                INSERT INTO labs.temperatura_ponto(id,organizacao_id,unidade_id,codigo,nome,categoria,area,
                    min_temp,max_temp,min_umidade,max_umidade,termometro,certificado,validade_calibracao,
                    frequencia,observacoes,envio,criado_por)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """).params(id,c.organizacaoId(),unidade,codigo,nome,categoria,area,
                    d.minTemp(),d.maxTemp(),d.minUmidade(),d.maxUmidade(),termometro,certificado,
                    d.validadeCalibracao(),frequencia,observacoes,d.envio(),vinculo).update();
            return ResponseEntity.status(CREATED).body(Map.of("id",id));
        }

        var atual=buscarPonto(c.organizacaoId(),unidade,id,true);
        if (d.revisao()!=atual.revisao())
            throw new Falha(CONFLICT,"O ponto foi alterado. Atualize a lista antes de continuar.");
        db.sql("""
            UPDATE labs.temperatura_ponto
            SET codigo=?,nome=?,categoria=?,area=?,min_temp=?,max_temp=?,min_umidade=?,max_umidade=?,
                termometro=?,certificado=?,validade_calibracao=?,frequencia=?,observacoes=?,
                revisao=revisao+1,atualizado_em=clock_timestamp()
            WHERE organizacao_id=? AND unidade_id=? AND id=?
            """).params(codigo,nome,categoria,area,d.minTemp(),d.maxTemp(),d.minUmidade(),d.maxUmidade(),
                termometro,certificado,d.validadeCalibracao(),frequencia,observacoes,
                c.organizacaoId(),unidade,id).update();
        return ResponseEntity.ok(Map.of("id",id));
    }

    private List<Medicao> consultarMedicoes(UUID org,UUID unidade,UUID ponto,Integer mes,Integer ano,
                                            LocalDate inicio,LocalDate fim,String situacao,boolean incluirAnuladas) {
        LocalDate de;
        LocalDate ate;
        if (inicio!=null && fim!=null) {
            exigir(!inicio.isAfter(fim),"Confira o período informado.");
            de=inicio;
            ate=fim;
        } else if (mes!=null && ano!=null) {
            exigir(mes>=1 && mes<=12 && ano>=1900 && ano<=9999,"Confira o mês e o ano.");
            YearMonth ym=YearMonth.of(ano,mes);
            de=ym.atDay(1);
            ate=ym.atEndOfMonth();
        } else {
            YearMonth ym=YearMonth.now();
            de=ym.atDay(1);
            ate=ym.atEndOfMonth();
        }
        String sit=situacao==null || situacao.isBlank() ? null : situacao.strip().toUpperCase(Locale.ROOT);
        exigir(sit==null || Set.of("CONFORME","NAO_CONFORME").contains(sit),"Situação inválida.");

        return db.sql("""
            SELECT m.id,m.ponto_id,p.nome AS ponto_nome,p.codigo AS ponto_codigo,
                   p.categoria AS ponto_categoria,p.area AS ponto_area,
                   m.data,m.hora,m.periodo,m.temp_min,m.temp_max,m.temp_atual,
                   m.temp_min_in,m.temp_max_in,m.umidade,m.situacao,m.acao_corretiva,m.observacoes,
                   m.foto_max_dados IS NOT NULL AS tem_foto_max,m.foto_max_nome,
                   m.foto_min_dados IS NOT NULL AS tem_foto_min,m.foto_min_nome,
                   m.revisao,m.anulada,m.motivo_anulacao,pe.identidade AS autor,m.criado_em
            FROM labs.temperatura_medicao m
            JOIN labs.temperatura_ponto p ON p.id=m.ponto_id
            JOIN admin.vinculo v ON v.id=m.vinculo_id
            JOIN admin.pessoa pe ON pe.id=v.pessoa_id
            WHERE m.organizacao_id=? AND m.unidade_id=?
              AND m.data BETWEEN ? AND ?
              AND (?::uuid IS NULL OR m.ponto_id=?)
              AND (?::text IS NULL OR m.situacao=?)
              AND (? OR NOT m.anulada)
            ORDER BY m.data DESC,m.hora DESC,m.criado_em DESC
            """).params(org,unidade,de,ate,ponto,ponto,sit,sit,incluirAnuladas).query(Medicao.class).list();
    }

    @GetMapping("/medicoes")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<Medicao> listarMedicoes(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                        @RequestParam(required=false) UUID unidade,
                                        @RequestParam(required=false) UUID ponto,
                                        @RequestParam(required=false) Integer mes,
                                        @RequestParam(required=false) Integer ano,
                                        @RequestParam(required=false) LocalDate inicio,
                                        @RequestParam(required=false) LocalDate fim,
                                        @RequestParam(required=false) String situacao,
                                        @RequestParam(defaultValue="false") boolean incluirAnuladas) {
        var c=rotinas.acesso(conta,vinculo,"temperatura");
        UUID u=resolverUnidade(c,unidade);
        return consultarMedicoes(c.organizacaoId(),u,ponto,mes,ano,inicio,fim,situacao,incluirAnuladas);
    }

    private void registrarEvento(UUID org,UUID unidade,UUID medicaoId,long revisao,String acao,
                                 UUID vinculo,String motivo,UUID leituraMax,UUID leituraMin) {
        db.sql("""
            INSERT INTO labs.temperatura_evento(organizacao_id,unidade_id,medicao_id,revisao,acao,vinculo_id,motivo,snapshot)
            SELECT organizacao_id,unidade_id,id,revisao,?,?,?,
                   jsonb_build_object('data',data,'hora',to_char(hora,'HH24:MI'),'periodo',periodo,
                       'tempMin',temp_min,'tempMax',temp_max,'tempAtual',temp_atual,
                       'tempMinIn',temp_min_in,'tempMaxIn',temp_max_in,'umidade',umidade,
                       'situacao',situacao,'acaoCorretiva',acao_corretiva,'observacoes',observacoes,
                       'temFotoMax',foto_max_dados IS NOT NULL,'temFotoMin',foto_min_dados IS NOT NULL,
                       'anulada',anulada,'leituraMax',?::uuid,'leituraMin',?::uuid)
            FROM labs.temperatura_medicao WHERE id=?
            """).params(acao,vinculo,motivo,leituraMax,leituraMin,medicaoId).update();
    }

    private void conferirLeitura(UUID evento,String lado,UUID org,UUID unidade,UUID vinculo,UUID ponto,
                                 FotoValidada foto,Boolean remover) {
        if (evento==null) return;
        exigir(foto!=null && !Boolean.TRUE.equals(remover) && db.sql("""
            SELECT EXISTS(SELECT FROM labs.assistencia_evento WHERE id=? AND organizacao_id=? AND unidade_id=?
              AND vinculo_id=? AND alvo=? AND recurso=? AND resultado='sugestao')
            """).params(evento,org,unidade,vinculo,ponto,"visor_"+lado).query(Boolean.class).single(),
            "A leitura não corresponde ao contexto da medição. Confira a foto novamente.");
    }

    @PostMapping("/medicoes")
    @Transactional
    public ResponseEntity<Map<String,Object>> salvarMedicao(@AuthenticationPrincipal PortalCliente.Conta conta,
                                                            @PathVariable UUID vinculo,@RequestBody PedidoMedicao d) {
        var c=rotinas.acesso(conta,vinculo,"temperatura");
        UUID unidade=resolverUnidade(c,d.unidade());
        String acao=texto(d.acao(),12);
        boolean registrar="registrar".equals(acao);
        boolean editar="editar".equals(acao);
        boolean anular="anular".equals(acao);
        exigir(registrar || editar || anular,"Ação desconhecida para a medição.");

        if (anular) {
            if (!"administrador".equals(c.papel()))
                throw new Falha(FORBIDDEN,"Somente a administração da empresa pode anular medições.");
            exigir(d.id()!=null && d.revisao()!=null,"Informe a medição e a revisão.");
            String motivo=texto(d.motivo(),240);
            record Estado(long revisao,boolean anulada) {}
            var atual=db.sql("""
                SELECT revisao,anulada FROM labs.temperatura_medicao
                WHERE organizacao_id=? AND unidade_id=? AND id=? FOR UPDATE
                """).params(c.organizacaoId(),unidade,d.id()).query(Estado.class).optional()
                .orElseThrow(()->new Falha(NOT_FOUND,"Medição indisponível."));
            if (d.revisao()!=atual.revisao())
                throw new Falha(CONFLICT,"A medição foi alterada. Atualize a lista.");
            exigir(!atual.anulada(),"Esta medição já foi anulada.");
            long novaRev=atual.revisao()+1;
            db.sql("""
                UPDATE labs.temperatura_medicao
                SET anulada=true,motivo_anulacao=?,revisao=?,atualizado_em=clock_timestamp()
                WHERE organizacao_id=? AND unidade_id=? AND id=?
                """).params(motivo,novaRev,c.organizacaoId(),unidade,d.id()).update();
            registrarEvento(c.organizacaoId(),unidade,d.id(),novaRev,"anular",vinculo,motivo,null,null);
            return ResponseEntity.ok(Map.of("id",d.id(),"revisao",novaRev));
        }

        exigir(d.pontoId()!=null,"Selecione um ponto de monitoramento.");
        var ponto=buscarPonto(c.organizacaoId(),unidade,d.pontoId(),false);
        if (registrar) {
            exigir(d.envio()!=null && d.id()==null,"Confira o envio da medição.");
            exigir(ponto.ativo(),"Não é possível registrar medição em ponto inativo.");
        } else {
            exigir(d.id()!=null && d.revisao()!=null,"Informe a medição e a revisão.");
        }

        LocalDate data=d.data()!=null ? d.data() : LocalDate.now();
        validarData(data,false);
        LocalTime hora=d.hora()!=null ? d.hora().withSecond(0).withNano(0) : LocalTime.now().withSecond(0).withNano(0);
        String periodo=d.periodo()==null || d.periodo().isBlank() ? "UNICO" : texto(d.periodo(),20).toUpperCase(Locale.ROOT);
        exigir(PERIODOS.contains(periodo),"Período inválido.");
        exigir(decimalValido(d.tempMin(),-999.99,999.99) && decimalValido(d.tempMax(),-999.99,999.99)
            && d.tempMin().compareTo(d.tempMax())<=0,"Confira as temperaturas mínima e máxima.");
        if (d.tempAtual()!=null) exigir(decimalValido(d.tempAtual(),-999.99,999.99),"Temperatura atual inválida.");
        if (d.tempMinIn()!=null) exigir(decimalValido(d.tempMinIn(),-999.99,999.99),"Mínima interna (IN) inválida.");
        if (d.tempMaxIn()!=null) exigir(decimalValido(d.tempMaxIn(),-999.99,999.99),"Máxima interna (IN) inválida.");
        if (d.tempMinIn()!=null && d.tempMaxIn()!=null)
            exigir(d.tempMinIn().compareTo(d.tempMaxIn())<=0,"A mínima interna (IN) não pode superar a máxima interna.");
        if (d.umidade()!=null) exigir(decimalValido(d.umidade(),0,100),"A umidade deve ficar entre 0 e 100%.");

        BigDecimal tempAtual=d.tempAtual();
        if (tempAtual==null && d.tempMinIn()!=null && d.tempMaxIn()!=null) {
            tempAtual=d.tempMinIn().add(d.tempMaxIn()).divide(BigDecimal.valueOf(2),1,RoundingMode.HALF_UP);
        }
        String situacao=avaliarSituacao(ponto,d.tempMin(),d.tempMax(),d.umidade());
        String acaoCorretiva=opcional(d.acaoCorretiva(),500);
        String observacoes=opcional(d.observacoes(),500);
        if ("NAO_CONFORME".equals(situacao)) {
            exigir(!acaoCorretiva.isEmpty(),"Medição fora da faixa. Informe a ação corretiva adotada.");
        }
        var fotoMax=validarFoto(d.fotoMax());
        var fotoMin=validarFoto(d.fotoMin());
        conferirLeitura(d.leituraMax(),"max",c.organizacaoId(),unidade,vinculo,ponto.id(),fotoMax,d.removerFotoMax());
        conferirLeitura(d.leituraMin(),"min",c.organizacaoId(),unidade,vinculo,ponto.id(),fotoMin,d.removerFotoMin());

        if (registrar) {
            UUID id=UUID.randomUUID();
            db.sql("""
                INSERT INTO labs.temperatura_medicao(id,organizacao_id,unidade_id,ponto_id,envio,data,hora,periodo,
                    temp_min,temp_max,temp_atual,temp_min_in,temp_max_in,umidade,situacao,acao_corretiva,observacoes,
                    foto_max_tipo,foto_max_nome,foto_max_dados,foto_min_tipo,foto_min_nome,foto_min_dados,vinculo_id)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """).params(id,c.organizacaoId(),unidade,ponto.id(),d.envio(),data,hora,periodo,
                    d.tempMin(),d.tempMax(),tempAtual,d.tempMinIn(),d.tempMaxIn(),d.umidade(),situacao,
                    acaoCorretiva,observacoes,
                    fotoMax==null?null:fotoMax.tipo(),fotoMax==null?null:fotoMax.nome(),fotoMax==null?null:fotoMax.dados(),
                    fotoMin==null?null:fotoMin.tipo(),fotoMin==null?null:fotoMin.nome(),fotoMin==null?null:fotoMin.dados(),
                    vinculo).update();
            registrarEvento(c.organizacaoId(),unidade,id,1,"registrar",vinculo,"",d.leituraMax(),d.leituraMin());
            return ResponseEntity.status(CREATED).body(Map.of("id",id,"situacao",situacao,"revisao",1));
        }

        String motivo=texto(d.motivo(),240);
        record Atual(long revisao,boolean anulada,String fotoMaxTipo,String fotoMaxNome,byte[] fotoMaxDados,
                     String fotoMinTipo,String fotoMinNome,byte[] fotoMinDados) {}
        var atual=db.sql("""
            SELECT revisao,anulada,foto_max_tipo,foto_max_nome,foto_max_dados,
                   foto_min_tipo,foto_min_nome,foto_min_dados
            FROM labs.temperatura_medicao
            WHERE organizacao_id=? AND unidade_id=? AND id=? FOR UPDATE
            """).params(c.organizacaoId(),unidade,d.id()).query(Atual.class).optional()
            .orElseThrow(()->new Falha(NOT_FOUND,"Medição indisponível."));
        if (d.revisao()!=atual.revisao())
            throw new Falha(CONFLICT,"A medição foi alterada. Atualize a lista.");
        exigir(!atual.anulada(),"Medições anuladas não podem ser editadas.");

        String maxTipo=Boolean.TRUE.equals(d.removerFotoMax()) ? null : fotoMax!=null ? fotoMax.tipo() : atual.fotoMaxTipo();
        String maxNome=Boolean.TRUE.equals(d.removerFotoMax()) ? null : fotoMax!=null ? fotoMax.nome() : atual.fotoMaxNome();
        byte[] maxDados=Boolean.TRUE.equals(d.removerFotoMax()) ? null : fotoMax!=null ? fotoMax.dados() : atual.fotoMaxDados();
        String minTipo=Boolean.TRUE.equals(d.removerFotoMin()) ? null : fotoMin!=null ? fotoMin.tipo() : atual.fotoMinTipo();
        String minNome=Boolean.TRUE.equals(d.removerFotoMin()) ? null : fotoMin!=null ? fotoMin.nome() : atual.fotoMinNome();
        byte[] minDados=Boolean.TRUE.equals(d.removerFotoMin()) ? null : fotoMin!=null ? fotoMin.dados() : atual.fotoMinDados();

        long novaRev=atual.revisao()+1;
        db.sql("""
            UPDATE labs.temperatura_medicao
            SET ponto_id=?,data=?,hora=?,periodo=?,temp_min=?,temp_max=?,temp_atual=?,temp_min_in=?,temp_max_in=?,
                umidade=?,situacao=?,acao_corretiva=?,observacoes=?,
                foto_max_tipo=?,foto_max_nome=?,foto_max_dados=?,foto_min_tipo=?,foto_min_nome=?,foto_min_dados=?,
                revisao=?,atualizado_em=clock_timestamp()
            WHERE organizacao_id=? AND unidade_id=? AND id=?
            """).params(ponto.id(),data,hora,periodo,d.tempMin(),d.tempMax(),tempAtual,d.tempMinIn(),d.tempMaxIn(),
                d.umidade(),situacao,acaoCorretiva,observacoes,
                maxTipo,maxNome,maxDados,minTipo,minNome,minDados,
                novaRev,c.organizacaoId(),unidade,d.id()).update();
        registrarEvento(c.organizacaoId(),unidade,d.id(),novaRev,"editar",vinculo,motivo,d.leituraMax(),d.leituraMin());
        return ResponseEntity.ok(Map.of("id",d.id(),"situacao",situacao,"revisao",novaRev));
    }

    @GetMapping("/medicoes/{id}/historico")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<Evento> historico(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                  @PathVariable UUID id,@RequestParam(required=false) UUID unidade) {
        var c=rotinas.acesso(conta,vinculo,"temperatura");
        UUID u=resolverUnidade(c,unidade);
        return db.sql("""
            SELECT e.revisao,e.acao,pe.identidade AS autor,e.motivo,e.instante,
                   (e.snapshot->>'data')::date AS data,
                   (e.snapshot->>'hora')::time AS hora,
                   e.snapshot->>'periodo' AS periodo,
                   (e.snapshot->>'tempMin')::numeric AS temp_min,
                   (e.snapshot->>'tempMax')::numeric AS temp_max,
                   (e.snapshot->>'tempAtual')::numeric AS temp_atual,
                   (e.snapshot->>'umidade')::numeric AS umidade,
                   e.snapshot->>'situacao' AS situacao,
                   e.snapshot->>'acaoCorretiva' AS acao_corretiva,
                   e.snapshot->>'observacoes' AS observacoes,
                   (e.snapshot->>'leituraMax' IS NOT NULL OR e.snapshot->>'leituraMin' IS NOT NULL) AS assistida
            FROM labs.temperatura_evento e
            JOIN admin.vinculo v ON v.id=e.vinculo_id
            JOIN admin.pessoa pe ON pe.id=v.pessoa_id
            WHERE e.organizacao_id=? AND e.unidade_id=? AND e.medicao_id=?
            ORDER BY e.revisao DESC
            """).params(c.organizacaoId(),u,id).query(Evento.class).list();
    }

    @GetMapping("/medicoes/{id}/foto/{lado:max|min}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<byte[]> foto(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                       @PathVariable UUID id,@PathVariable String lado,
                                       @RequestParam(required=false) UUID unidade) {
        var c=rotinas.acesso(conta,vinculo,"temperatura");
        UUID u=resolverUnidade(c,unidade);
        String col="max".equals(lado) ? "foto_max_tipo AS tipo,foto_max_dados AS dados"
                                      : "foto_min_tipo AS tipo,foto_min_dados AS dados";
        record Binario(String tipo,byte[] dados) {}
        var bin=db.sql("SELECT "+col+" FROM labs.temperatura_medicao WHERE organizacao_id=? AND unidade_id=? AND id=?")
            .params(c.organizacaoId(),u,id).query(Binario.class).optional()
            .filter(b->b.dados()!=null && b.tipo()!=null)
            .orElseThrow(()->new Falha(NOT_FOUND,"Foto indisponível."));
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(bin.tipo()))
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header("X-Content-Type-Options","nosniff")
            .body(bin.dados());
    }

    @GetMapping("/exportar/{formato:csv|pdf}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<byte[]> exportar(@AuthenticationPrincipal PortalCliente.Conta conta,@PathVariable UUID vinculo,
                                           @PathVariable String formato,
                                           @RequestParam(required=false) UUID unidade,
                                           @RequestParam(required=false) UUID ponto,
                                           @RequestParam(required=false) Integer mes,
                                           @RequestParam(required=false) Integer ano,
                                           @RequestParam(required=false) LocalDate inicio,
                                           @RequestParam(required=false) LocalDate fim,
                                           @RequestParam(required=false) String situacao) {
        var c=rotinas.acesso(conta,vinculo,"temperatura");
        UUID u=resolverUnidade(c,unidade);
        String nomeUnidade=rotinas.unidades(c).stream().filter(x->x.id().equals(u))
            .map(RotinasLabs.Unidade::nome).findFirst().orElse("");
        var registros=consultarMedicoes(c.organizacaoId(),u,ponto,mes,ano,inicio,fim,situacao,false);
        Ponto filtroPonto=ponto==null ? null : buscarPonto(c.organizacaoId(),u,ponto,false);
        String periodoLabel=inicio!=null && fim!=null
            ? DATA_FMT.format(inicio)+" a "+DATA_FMT.format(fim)
            : (mes!=null && ano!=null ? YearMonth.of(ano,mes) : YearMonth.now()).format(DateTimeFormatter.ofPattern("MM/yyyy"));

        byte[] conteudo="pdf".equals(formato)
            ? gerarPdf(c,nomeUnidade,filtroPonto,periodoLabel,registros)
            : gerarCsv(nomeUnidade,registros);
        return ResponseEntity.ok()
            .header("Content-Disposition","attachment; filename=temperaturas."+formato)
            .header("Content-Type","pdf".equals(formato)?"application/pdf":"text/csv;charset=UTF-8")
            .body(conteudo);
    }

    // Compatibilidade com os atalhos existentes do painel (/produtos/labs/pontos e /produtos/labs/temperaturas).
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    List<PortalProdutos.Linha> listarMesAtual(PortalCliente.Contexto c) {
        var u=resolverUnidade(c,null);
        return consultarMedicoes(c.organizacaoId(),u,null,null,null,null,null,null,false).stream()
            .map(m->new PortalProdutos.Linha(m.pontoNome(),m.data(),m.hora(),m.tempMin(),m.tempMax(),m.situacao(),m.autor()))
            .toList();
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    List<PortalProdutos.Ponto> listarPontosAtivos(PortalCliente.Contexto c) {
        var u=resolverUnidade(c,null);
        return buscarPontos(c.organizacaoId(),u).stream().filter(Ponto::ativo)
            .map(p->new PortalProdutos.Ponto(p.id(),p.nome(),p.codigo())).toList();
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    byte[] exportarMesAtual(PortalCliente.Contexto c,String formato) {
        var u=resolverUnidade(c,null);
        String nomeUnidade=rotinas.unidades(c).stream().filter(x->x.id().equals(u))
            .map(RotinasLabs.Unidade::nome).findFirst().orElse("");
        var registros=consultarMedicoes(c.organizacaoId(),u,null,null,null,null,null,null,false);
        String periodo=YearMonth.now().format(DateTimeFormatter.ofPattern("MM/yyyy"));
        return "pdf".equals(formato) ? gerarPdf(c,nomeUnidade,null,periodo,registros) : gerarCsv(nomeUnidade,registros);
    }

    @Transactional
    PortalProdutos.Recibo salvarRapido(PortalCliente.Conta conta,UUID vinculo,boolean criarPonto,PortalProdutos.Dados d) {
        var c=rotinas.acesso(conta,vinculo,"temperatura");
        UUID u=resolverUnidade(c,null);
        if (criarPonto) {
            var res=salvarPonto(conta,vinculo,new PedidoPonto("criar",d.envio(),u,null,null,d.codigo(),d.nome(),
                d.categoria(),"GERAL",d.minima(),d.maxima(),null,null,"","",null,"DIARIO_1X",""));
            return new PortalProdutos.Recibo(res.getBody().get("id"));
        }
        var ponto=buscarPonto(c.organizacaoId(),u,d.ponto(),false);
        String situacao=avaliarSituacao(ponto,d.minima(),d.maxima(),null);
        String acaoCorretiva="NAO_CONFORME".equals(situacao) ? "Desvio registrado — pendente detalhamento na ficha." : "";
        var res=salvarMedicao(conta,vinculo,new PedidoMedicao("registrar",d.envio(),u,null,null,d.ponto(),
            LocalDate.now(),LocalTime.now().withSecond(0).withNano(0),"UNICO",d.minima(),d.maxima(),
            null,null,null,null,acaoCorretiva,"",null,null,false,false,null,null,null));
        return new PortalProdutos.Recibo((UUID)res.getBody().get("id"));
    }

    private static String csvCell(Object value) {
        if (value==null) return "";
        String s=value instanceof BigDecimal b ? b.stripTrailingZeros().toPlainString().replace('.',',')
            : value instanceof LocalDate d ? DATA_FMT.format(d)
            : value instanceof LocalTime t ? HORA_FMT.format(t)
            : value.toString();
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0))>=0) s="'"+s;
        if (s.contains(";") || s.contains("\"") || s.contains("\n") || s.contains("\r"))
            return "\""+s.replace("\"","\"\"")+"\"";
        return s;
    }

    private static byte[] gerarCsv(String unidade,List<Medicao> registros) {
        var sb=new StringBuilder("\uFEFF");
        sb.append("Unidade;Data;Hora;Período;Ponto;Código;Área;Mín OUT (°C);Máx OUT (°C);Atual (°C);Mín IN (°C);Máx IN (°C);Umidade (%);Situação;Ação corretiva;Observações;Fotos;Responsável\r\n");
        for (var r:registros) {
            int fotos=(r.temFotoMax()?1:0)+(r.temFotoMin()?1:0);
            var campos=List.<Object>of(unidade,r.data(),r.hora(),r.periodo(),r.pontoNome(),r.pontoCodigo(),
                r.pontoArea(),r.tempMin(),r.tempMax(),r.tempAtual()==null?"":r.tempAtual(),
                r.tempMinIn()==null?"":r.tempMinIn(),r.tempMaxIn()==null?"":r.tempMaxIn(),
                r.umidade()==null?"":r.umidade(),r.situacao(),r.acaoCorretiva(),r.observacoes(),fotos,r.autor());
            for (int i=0;i<campos.size();i++) {
                if (i>0) sb.append(';');
                sb.append(csvCell(campos.get(i)));
            }
            sb.append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static Color corMarca(String hex) {
        if (hex==null || !hex.matches("#[0-9a-fA-F]{6}")) return new Color(84,47,131);
        int r=Integer.parseInt(hex.substring(1,3),16);
        int g=Integer.parseInt(hex.substring(3,5),16);
        int b=Integer.parseInt(hex.substring(5,7),16);
        double lum=0.2126*r/255.0 + 0.7152*g/255.0 + 0.0722*b/255.0;
        if (lum>0.42) return new Color((int)(r*0.55),(int)(g*0.55),(int)(b*0.55));
        return new Color(r,g,b);
    }

    private static String num(BigDecimal n,String sufixo) {
        return n==null ? "—" : n.setScale(1,RoundingMode.HALF_UP).toPlainString().replace('.',',')+sufixo;
    }

    private byte[] gerarPdf(PortalCliente.Contexto c,String unidade,Ponto filtroPonto,
                            String periodo,List<Medicao> registros) {
        Color marca=corMarca(c.cor());
        Color alerta=new Color(163,43,40);
        Color alertaFundo=new Color(255,237,235);
        Color okFundo=new Color(229,245,235);
        Color neutroFundo=new Color(245,246,241);
        Color borda=new Color(220,224,214);

        String linhaInst=institucional.linhaIdentificacao(c.organizacaoId());
        String linhaCont=institucional.linhaContato(c.organizacaoId());
        String rodapeInst=institucional.rodape(c.organizacaoId());
        String rodapeBase=rodapeInst.isBlank()?c.empresa()+" · "+unidade+" · Controle Térmico":rodapeInst;
        var out=new ByteArrayOutputStream();
        var doc=new Document(PageSize.A4.rotate(),28,28,28,36);
        try {
            var writer=PdfWriter.getInstance(doc,out);
            writer.setPageEvent(new PdfPageEventHelper() {
                @Override public void onEndPage(PdfWriter w,Document p) {
                    ColumnText.showTextAligned(w.getDirectContent(),Element.ALIGN_LEFT,
                        new Phrase(rodapeBase+" · Página "+w.getPageNumber(),
                            FontFactory.getFont(FontFactory.HELVETICA,8,Font.NORMAL,Color.GRAY)),
                        p.left(),16,0);
                }
            });
            doc.open();

            Font fTitulo=FontFactory.getFont(FontFactory.HELVETICA,15,Font.BOLD,marca);
            Font fSub=FontFactory.getFont(FontFactory.HELVETICA,9,Font.NORMAL,new Color(89,98,88));
            Font fSecao=FontFactory.getFont(FontFactory.HELVETICA,10,Font.BOLD,marca);
            Font fHead=FontFactory.getFont(FontFactory.HELVETICA,8,Font.BOLD,Color.WHITE);
            Font fCel=FontFactory.getFont(FontFactory.HELVETICA,8,Font.NORMAL,new Color(32,40,32));
            Font fBold=FontFactory.getFont(FontFactory.HELVETICA,8,Font.BOLD,new Color(32,40,32));
            Font fAlerta=FontFactory.getFont(FontFactory.HELVETICA,8,Font.BOLD,alerta);

            doc.add(new Paragraph(c.empresa()+" · "+unidade,fSub));
            if (!linhaInst.isBlank()) doc.add(new Paragraph(linhaInst,FontFactory.getFont(FontFactory.HELVETICA,8,Font.NORMAL,new Color(60,68,60))));
            if (!linhaCont.isBlank()) doc.add(new Paragraph(linhaCont,FontFactory.getFont(FontFactory.HELVETICA,8,Font.NORMAL,Color.GRAY)));
            var h1=new Paragraph("Folha de Controle de Temperatura e Termohigrometria · "+periodo,fTitulo);
            h1.setSpacingAfter(8);
            doc.add(h1);

            PdfPTable meta=new PdfPTable(4);
            meta.setWidthPercentage(100);
            meta.setSpacingAfter(8);
            String equip=filtroPonto!=null ? filtroPonto.nome()+" ("+filtroPonto.codigo()+")" : "Todos os pontos da unidade";
            String area=filtroPonto!=null ? filtroPonto.area() : "Todas as áreas";
            String faixaT=filtroPonto!=null ? num(filtroPonto.minTemp()," °C")+" a "+num(filtroPonto.maxTemp()," °C") : "Conforme cada ponto";
            String faixaU=filtroPonto!=null && filtroPonto.minUmidade()!=null
                ? num(filtroPonto.minUmidade(),"%")+" a "+num(filtroPonto.maxUmidade(),"%") : "Não aplicável / por ponto";
            String term=filtroPonto!=null && !filtroPonto.termometro().isEmpty() ? filtroPonto.termometro() : "—";
            String cert=filtroPonto!=null && !filtroPonto.certificado().isEmpty() ? filtroPonto.certificado() : "—";
            String val=filtroPonto!=null && filtroPonto.validadeCalibracao()!=null ? DATA_FMT.format(filtroPonto.validadeCalibracao()) : "—";

            for (String[] par:new String[][]{
                {"Equipamento / Local",equip},{"Setor / Área",area},{"Faixa Térmica",faixaT},{"Faixa de Umidade",faixaU},
                {"Termômetro",term},{"Certificado",cert},{"Validade Calibração",val},{"Período",periodo}
            }) {
                var cell=new PdfPCell();
                cell.setPadding(4);
                cell.setBorderColor(borda);
                cell.setBackgroundColor(neutroFundo);
                var p=new Phrase();
                p.add(new Phrase(par[0]+": ",fBold));
                p.add(new Phrase(par[1],fCel));
                cell.addElement(p);
                meta.addCell(cell);
            }
            doc.add(meta);

            int total=registros.size();
            long conformes=registros.stream().filter(r->"CONFORME".equals(r.situacao())).count();
            long naoConformes=total-conformes;
            double taxa=total>0 ? conformes*100.0/total : 100.0;
            BigDecimal menor=registros.stream().map(Medicao::tempMin).min(BigDecimal::compareTo).orElse(null);
            BigDecimal maior=registros.stream().map(Medicao::tempMax).max(BigDecimal::compareTo).orElse(null);

            PdfPTable kpi=new PdfPTable(4);
            kpi.setWidthPercentage(100);
            kpi.setSpacingAfter(8);
            for (Object[] box:new Object[][]{
                {"Total de registros",String.valueOf(total),neutroFundo},
                {"Conformes / Não conformes",conformes+" / "+naoConformes,naoConformes>0?alertaFundo:okFundo},
                {"Taxa de conformidade",String.format(Locale.ROOT,"%.1f%%",taxa).replace('.',','),taxa>=95?okFundo:alertaFundo},
                {"Faixa registrada (OUT)",menor==null?"—":num(menor," °C")+" a "+num(maior," °C"),neutroFundo}
            }) {
                var cell=new PdfPCell();
                cell.setPadding(5);
                cell.setBorderColor(borda);
                cell.setBackgroundColor((Color)box[2]);
                var t1=new Paragraph((String)box[0],fSub);
                t1.setAlignment(Element.ALIGN_CENTER);
                var t2=new Paragraph((String)box[1],FontFactory.getFont(FontFactory.HELVETICA,10,Font.BOLD,new Color(32,40,32)));
                t2.setAlignment(Element.ALIGN_CENTER);
                cell.addElement(t1);
                cell.addElement(t2);
                kpi.addCell(cell);
            }
            doc.add(kpi);

            PdfPTable tab=new PdfPTable(new float[]{9,6,8,19,8,8,8,7,11,16});
            tab.setWidthPercentage(100);
            tab.setHeaderRows(1);
            tab.setSplitLate(false);
            for (String h:new String[]{"Data","Hora","Período","Ponto","Mín OUT","Máx OUT","Atual","UR","Situação","Responsável"}) {
                var cell=new PdfPCell(new Phrase(h,fHead));
                cell.setBackgroundColor(marca);
                cell.setPadding(4);
                cell.setHorizontalAlignment(Element.ALIGN_CENTER);
                cell.setBorderColor(marca);
                tab.addCell(cell);
            }
            if (registros.isEmpty()) {
                var empty=new PdfPCell(new Phrase("Nenhum registro de temperatura no período selecionado.",fCel));
                empty.setColspan(10);
                empty.setHorizontalAlignment(Element.ALIGN_CENTER);
                empty.setPadding(10);
                tab.addCell(empty);
            }
            for (var r:registros) {
                boolean nc="NAO_CONFORME".equals(r.situacao());
                Font f=nc ? fAlerta : fCel;
                Color bg=nc ? alertaFundo : Color.WHITE;
                String[] vals={DATA_FMT.format(r.data()),HORA_FMT.format(r.hora()),r.periodo(),
                    r.pontoNome()+" ("+r.pontoCodigo()+")",num(r.tempMin()," °C"),num(r.tempMax()," °C"),
                    num(r.tempAtual()," °C"),num(r.umidade(),"%"),nc?"Não conforme":"Conforme",r.autor()};
                for (int i=0;i<vals.length;i++) {
                    var cell=new PdfPCell(new Phrase(vals[i],f));
                    cell.setPadding(4);
                    cell.setBorderColor(borda);
                    cell.setBackgroundColor(i==8 ? (nc?alertaFundo:okFundo) : bg);
                    if (i<=2 || i==8) cell.setHorizontalAlignment(Element.ALIGN_CENTER);
                    else if (i>=4 && i<=7) cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
                    tab.addCell(cell);
                }
            }
            doc.add(tab);

            var desvios=registros.stream()
                .filter(r->"NAO_CONFORME".equals(r.situacao()) || !r.acaoCorretiva().isEmpty()).toList();
            if (!desvios.isEmpty()) {
                var h2=new Paragraph("Registro de Não Conformidades e Ações Corretivas",fSecao);
                h2.setSpacingBefore(10);
                h2.setSpacingAfter(4);
                doc.add(h2);
                PdfPTable ncTab=new PdfPTable(new float[]{12,18,45,25});
                ncTab.setWidthPercentage(100);
                ncTab.setHeaderRows(1);
                for (String h:new String[]{"Data / Hora","Ponto","Ação corretiva / Observação","Responsável"}) {
                    var cell=new PdfPCell(new Phrase(h,fHead));
                    cell.setBackgroundColor(alerta);
                    cell.setPadding(4);
                    cell.setBorderColor(alerta);
                    ncTab.addCell(cell);
                }
                for (var nc:desvios) {
                    String desc=!nc.acaoCorretiva().isEmpty() ? nc.acaoCorretiva() : nc.observacoes();
                    for (String valCol:new String[]{
                        DATA_FMT.format(nc.data())+" "+HORA_FMT.format(nc.hora()),
                        nc.pontoNome()+" ("+nc.pontoCodigo()+")",desc,nc.autor()
                    }) {
                        var cell=new PdfPCell(new Phrase(valCol,fCel));
                        cell.setPadding(4);
                        cell.setBorderColor(borda);
                        ncTab.addCell(cell);
                    }
                }
                doc.add(ncTab);
            }

            PdfPTable sig=new PdfPTable(2);
            sig.setWidthPercentage(100);
            sig.setSpacingBefore(16);
            sig.setKeepTogether(true);
            for (String cargo:new String[]{"Responsável Técnico","Supervisão da Qualidade"}) {
                var cell=new PdfPCell();
                cell.setBorder(Rectangle.NO_BORDER);
                cell.addElement(new Paragraph("____________________________________________",fCel));
                cell.addElement(new Paragraph(cargo,fBold));
                cell.addElement(new Paragraph("Data: ____/____/________",fSub));
                sig.addCell(cell);
            }
            doc.add(sig);

            var rodape=new Paragraph("Emitido em "+DATA_FMT.format(LocalDate.now())
                +" via Hexxon Labs ("+c.empresa()+") · Referência regulatória ANVISA RDC 978/2025 e RDC 786/2023.",fSub);
            rodape.setSpacingBefore(10);
            rodape.setAlignment(Element.ALIGN_CENTER);
            doc.add(rodape);
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new Falha(INTERNAL_SERVER_ERROR,"Não foi possível gerar a folha mensal em PDF.");
        }
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<Map<String,String>> repetido() {
        return ResponseEntity.status(CONFLICT).body(Map.of("erro","Cadastro ou envio já registrado. Atualize a lista."));
    }

    @ExceptionHandler(Falha.class)
    ResponseEntity<Map<String,String>> falha(Falha f) {
        return ResponseEntity.status(f.status).body(Map.of("erro",f.getMessage()));
    }
}
