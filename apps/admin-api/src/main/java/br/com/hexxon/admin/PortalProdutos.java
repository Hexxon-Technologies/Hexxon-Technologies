package br.com.hexxon.admin;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class PortalProdutos {
    record Entrada(String codigo, PortalCliente.Contexto contexto, List<String> modulos,
                   boolean temperaturas, LabsEnsaio.Integracoes integracoes,boolean revisarCQ) {}
    record Linha(String ponto, LocalDate data, LocalTime hora, BigDecimal minima, BigDecimal maxima, String estado, String responsavel) {}

    private final RotinasLabs rotinas;
    private final LabsEnsaio ensaio;
    private final Temperatura temperatura;

    PortalProdutos(LabsEnsaio ensaio, RotinasLabs rotinas, Temperatura temperatura) {
        this.ensaio=ensaio;
        this.rotinas=rotinas;
        this.temperatura=temperatura;
    }

    Entrada entrar(PortalCliente.Conta conta, UUID vinculo, String codigo) {
        if (!"labs".equals(codigo))
            throw new GestaoEmpresaService.Falha(HttpStatus.NOT_FOUND,"Produto indisponível.");
        var abertura=ensaio.abertura(conta,vinculo);
        var area=abertura.area();
        if (!area.labsDisponivel() || area.modulosLabs().isEmpty())
            throw new GestaoEmpresaService.Falha(HttpStatus.FORBIDDEN,"Labs indisponível para este vínculo.");
        var links=abertura.links();
        boolean tempNativa=area.modulosLabs().contains("manutencao_temperaturas");
        return new Entrada(codigo,area.contexto(),area.modulosLabs(),tempNativa,links,
            "administrador".equals(area.contexto().papel()) && area.modulosLabs().contains("controle_qualidade")
            && area.permissoes().containsAll(List.of("importar_cq","registrar_cq")));
    }

    record Dia(LocalDate data,long total) {}
    record Recente(String ponto,LocalTime hora,String responsavel) {}
    record Resumo(LocalDate data,int ativos,List<Ponto> semRegistro,List<Dia> semana,List<Recente> recentes,long naoConformesMes,long calibracoesVencendo) {}
    record Lote(int fichas,int retidas,int blocosRetidos) {}
    record Painel(Entrada entrada,Resumo temperatura,Lote cobas,boolean falhaTemperatura,RotinasLabs.PainelUnidade rotinas) {}

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Painel painel(PortalCliente.Conta conta, UUID vinculo) {
        var entrada=entrar(conta,vinculo,"labs");
        Lote cobas=null;
        if (entrada.integracoes().cobas()) {
            var lote=ensaio.lote(conta,vinculo);
            cobas=new Lote(lote.fichas().size(),lote.fichasRetidas(),lote.blocosRetidos());
        }
        Resumo resumoTemp=entrada.temperaturas() ? temperatura.resumoPainel(entrada.contexto()) : null;
        return new Painel(entrada,resumoTemp,cobas,false,rotinas.resumo(entrada,resumoTemp));
    }

    record Ponto(UUID id,String nome,String codigo) {}
    record Dados(UUID envio,UUID ponto,String nome,String codigo,String categoria,BigDecimal minima,BigDecimal maxima) {}
    record Recibo(UUID id) {}

    private PortalCliente.Contexto autorizar(PortalCliente.Conta conta, UUID vinculo) {
        var entrada=entrar(conta,vinculo,"labs");
        if (!entrada.temperaturas())
            throw new GestaoEmpresaService.Falha(HttpStatus.FORBIDDEN,"Temperatura indisponível para este vínculo.");
        return entrada.contexto();
    }

    List<Linha> temperaturas(PortalCliente.Conta conta, UUID vinculo) {
        return temperatura.listarMesAtual(autorizar(conta,vinculo));
    }

    List<Ponto> pontos(PortalCliente.Conta conta, UUID vinculo) {
        return temperatura.listarPontosAtivos(autorizar(conta,vinculo));
    }

    byte[] exportar(PortalCliente.Conta conta, UUID vinculo, String formato) {
        return temperatura.exportarMesAtual(autorizar(conta,vinculo),formato);
    }

    private boolean valorValido(BigDecimal n) {
        return n!=null && n.scale()>=0 && n.scale()<=2 && n.precision()-n.scale()<=3;
    }

    Recibo salvar(PortalCliente.Conta conta, UUID vinculo, String recurso, Dados d) {
        autorizar(conta,vinculo);
        boolean ponto="pontos".equals(recurso);
        if (d.envio()==null || !valorValido(d.minima()) || !valorValido(d.maxima())
                || d.minima().compareTo(d.maxima())>0)
            throw new GestaoEmpresaService.Falha(HttpStatus.BAD_REQUEST,"Confira a mínima e a máxima.");
        if (ponto) {
            if (d.nome()==null || !d.nome().matches("[\\p{L}0-9][\\p{L}0-9 ._()/+-]{0,99}")
                    || d.codigo()==null || !d.codigo().matches("[A-Z0-9][A-Z0-9_-]{0,49}")
                    || d.categoria()==null || !List.of("GELADEIRA","FREEZER","ESTUFA","BANHO_MARIA","AMBIENTE","OUTRO").contains(d.categoria()))
                throw new GestaoEmpresaService.Falha(HttpStatus.BAD_REQUEST,"Confira o nome, o código e a categoria.");
        } else if (d.ponto()==null) {
            throw new GestaoEmpresaService.Falha(HttpStatus.BAD_REQUEST,"Selecione um ponto ativo.");
        }
        return temperatura.salvarRapido(conta,vinculo,ponto,d);
    }
}
