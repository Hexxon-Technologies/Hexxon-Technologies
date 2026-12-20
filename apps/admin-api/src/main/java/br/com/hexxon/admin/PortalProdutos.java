package br.com.hexxon.admin;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Service
class PortalProdutos {
    record Entrada(String codigo, PortalCliente.Contexto contexto, List<String> modulos,
                   boolean temperaturas, LabsEnsaio.Integracoes integracoes) {}
    record Linha(String ponto, LocalDate data, LocalTime hora, BigDecimal minima, BigDecimal maxima, String estado, String responsavel) {}

    private final RotinasLabs rotinas;
    private final LabsEnsaio ensaio;
    private final RestClient labs;

    PortalProdutos(LabsEnsaio ensaio, RotinasLabs rotinas, @Value("${HX_ENV}") String ambiente,
                   @Value("${HX_LABS_PORT:0}") int porta, @Value("${HX_PORTAL_LABS:}") String chave) {
        this.ensaio=ensaio;
        this.rotinas=rotinas;
        if (porta==0 && chave.isEmpty()) {
            labs=null;
            return;
        }
        if (!"homologacao".equals(ambiente) || porta<1 || porta>65535 || chave.length()<40)
            throw new IllegalArgumentException("O acesso integrado requer homologação local.");
        var factory=new SimpleClientHttpRequestFactory() {
            @Override protected void prepareConnection(java.net.HttpURLConnection connection, String method)
                    throws java.io.IOException {
                super.prepareConnection(connection,method);
                connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(5000);
        labs=RestClient.builder().requestFactory(factory)
            .baseUrl("http://127.0.0.1:"+porta)
            .defaultHeaders(headers->headers.setBasicAuth("portal-local",chave)).build();
    }

    Entrada entrar(PortalCliente.Conta conta, UUID vinculo, String codigo) {
        if (!"labs".equals(codigo))
            throw new GestaoEmpresaService.Falha(HttpStatus.NOT_FOUND,"Produto indisponível.");
        var abertura=ensaio.abertura(conta,vinculo);
        var area=abertura.area();
        if (!area.labsDisponivel() || area.modulosLabs().isEmpty())
            throw new GestaoEmpresaService.Falha(HttpStatus.FORBIDDEN,"Labs indisponível para este vínculo.");
        var links=abertura.links();
        return new Entrada(codigo,area.contexto(),area.modulosLabs(),
            labs!=null && links.temperatura()!=null,links);
    }

    record Dia(LocalDate data,long total) {}
    record Recente(String ponto,LocalTime hora,String responsavel) {}
    record Resumo(LocalDate data,int ativos,List<Ponto> semRegistro,List<Dia> semana,List<Recente> recentes) {}
    record Lote(int fichas,int retidas,int blocosRetidos) {}
    record Painel(Entrada entrada,Resumo temperatura,Lote cobas,boolean falhaTemperatura,RotinasLabs.PainelUnidade rotinas) {}

    Painel painel(PortalCliente.Conta conta, UUID vinculo) {
        var entrada=entrar(conta,vinculo,"labs");
        Lote cobas=null;
        if (entrada.integracoes().cobas()) {
            var lote=ensaio.lote(conta,vinculo);
            cobas=new Lote(lote.fichas().size(),lote.fichasRetidas(),lote.blocosRetidos());
        }
        Resumo temperatura=null;
        if (entrada.temperaturas()) {
            try {
                temperatura=enviar(labs.get().uri("/hexxon-local/painel"),Resumo.class);
            } catch (GestaoEmpresaService.Falha e) {
                if (e.status!=HttpStatus.SERVICE_UNAVAILABLE) throw e;
            }
        }
        return new Painel(entrada,temperatura,cobas,entrada.temperaturas() && temperatura==null,rotinas.resumo(entrada));
    }

    record Ponto(UUID id,String nome,String codigo) {}
    record Autor(UUID pessoa,UUID vinculo,UUID organizacao,UUID unidade,String nome) {}
    record Dados(UUID envio,UUID ponto,String nome,String codigo,String categoria,BigDecimal minima,BigDecimal maxima) {}
    record Pedido(Autor autor,Dados dados) {}
    record Recibo(UUID id) {}

    private PortalCliente.Contexto autorizar(PortalCliente.Conta conta, UUID vinculo) {
        var entrada=entrar(conta,vinculo,"labs");
        if (!entrada.temperaturas())
            throw new GestaoEmpresaService.Falha(HttpStatus.FORBIDDEN,"Temperatura indisponível para este vínculo.");
        return entrada.contexto();
    }

    List<Linha> temperaturas(PortalCliente.Conta conta, UUID vinculo) {
        autorizar(conta,vinculo);
        return List.of(enviar(labs.get().uri("/hexxon-local/temperaturas"),Linha[].class));
    }

    List<Ponto> pontos(PortalCliente.Conta conta, UUID vinculo) {
        autorizar(conta,vinculo);
        return List.of(enviar(labs.get().uri("/hexxon-local/pontos"),Ponto[].class));
    }

    byte[] exportar(PortalCliente.Conta conta, UUID vinculo, String formato) {
        autorizar(conta,vinculo);
        return enviar(labs.get().uri("/hexxon-local/"+("pdf".equals(formato)?"pdf":"csv")),byte[].class);
    }

    private boolean valorValido(BigDecimal n) {
        return n!=null && n.scale()>=0 && n.scale()<=2 && n.precision()-n.scale()<=3;
    }

    Recibo salvar(PortalCliente.Conta conta, UUID vinculo, String recurso, Dados d) {
        var c=autorizar(conta,vinculo);
        boolean ponto="pontos".equals(recurso);
        if (d.envio()==null || !valorValido(d.minima()) || !valorValido(d.maxima())
                || d.minima().compareTo(d.maxima())>0)
            throw new GestaoEmpresaService.Falha(HttpStatus.BAD_REQUEST,"Confira a mínima e a máxima.");
        if (ponto) {
            if (d.nome()==null || !d.nome().matches("[\\p{L}0-9][\\p{L}0-9 ._()/+-]{0,99}")
                    || d.codigo()==null || !d.codigo().matches("[A-Z0-9][A-Z0-9_-]{0,49}")
                    || d.categoria()==null || !List.of("GELADEIRA","FREEZER","AMBIENTE").contains(d.categoria()))
                throw new GestaoEmpresaService.Falha(HttpStatus.BAD_REQUEST,"Confira o nome, o código e a categoria.");
        } else if (d.ponto()==null) {
            throw new GestaoEmpresaService.Falha(HttpStatus.BAD_REQUEST,"Selecione um ponto ativo.");
        }
        String nome=conta.getUsername();
        if (nome.length()>100 || !Character.isLetterOrDigit(nome.charAt(0))) nome="Portal "+conta.pessoa;
        var autor=new Autor(conta.pessoa,vinculo,c.organizacaoId(),c.unidadeId(),nome);
        return enviar(labs.post().uri(ponto?"/hexxon-local/pontos":"/hexxon-local/temperaturas")
            .header("X-Hexxon-Origem","portal").body(new Pedido(autor,d)),Recibo.class);
    }

    private <T> T enviar(RestClient.RequestHeadersSpec<?> req, Class<T> tipo) {
        try {
            var resposta=req.retrieve().toEntity(tipo);
            if (resposta.getStatusCode()==HttpStatus.OK && resposta.getBody()!=null) return resposta.getBody();
        } catch (org.springframework.web.client.HttpClientErrorException erro) {
            if (List.of(400,404,409,422).contains(erro.getStatusCode().value()))
                throw new GestaoEmpresaService.Falha(HttpStatus.CONFLICT,
                    "Confira o código, o ponto e se este envio já foi registrado.");
        } catch (RestClientException ignored) {
            // Nunca expor detalhes internos do adaptador ao navegador.
        }
        throw new GestaoEmpresaService.Falha(HttpStatus.SERVICE_UNAVAILABLE,
            "Labs indisponível. Consulte o histórico antes de reenviar.");
    }
}
