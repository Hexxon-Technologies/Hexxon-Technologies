package br.com.hexxon.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class LabsEnsaio {
    record Medicao(String exame, String valor, String unidade) {}
    record Ficha(String amostra, List<Medicao> medicoes) {}
    record Lote(String origem, String revisaoColetor, int revisaoFila, int fichasRetidas, int blocosRetidos,
                List<Ficha> fichas) {}
    record Integracoes(String labBio, String temperatura, boolean cobas) {}

    record Abertura(PortalCliente.Area area, Integracoes links) {}

    private final PortalCliente portal;
    private final JdbcClient db;
    private final URI labBio;
    private final Lote lote;

    LabsEnsaio(PortalCliente portal, JdbcClient db, ObjectMapper mapper,
               @Value("${HX_ENV}") String ambiente,
               @Value("${HX_LABBIO_ENSAIO_URL:}") String url,
               @Value("${HX_COBAS_ENSAIO_ARQUIVO:}") String arquivo) throws IOException {
        this.portal = portal;
        this.db = db;
        if (url.isEmpty() && arquivo.isEmpty()) {
            this.labBio = null;
            this.lote = null;
            return;
        }
        var endereco = URI.create(url);
        if (!"homologacao".equals(ambiente) || !"http".equals(endereco.getScheme())
                || !"127.0.0.1".equals(endereco.getHost()) || endereco.getPort() < 1
                || !"/".equals(endereco.getRawPath()) || endereco.getRawUserInfo() != null
                || endereco.getRawQuery() != null || endereco.getRawFragment() != null || arquivo.isBlank()) {
            throw new IllegalArgumentException("Configure o ensaio do Labs em homologação local.");
        }
        this.labBio = endereco;
        var path = Path.of(arquivo);
        if (Files.size(path) > 64_000) throw new IllegalArgumentException("Lote de ensaio excede o tamanho permitido.");
        this.lote = mapper.readValue(path.toFile(), Lote.class);
        if (!"COBAS MIRA · simulação".equals(lote.origem()) || lote.fichas() == null
                || lote.fichas().isEmpty() || lote.fichas().stream().anyMatch(f -> !f.amostra().matches("FIC-[0-9]{3}"))) {
            throw new IllegalArgumentException("Lote fictício inválido.");
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Integracoes integracoes(PortalCliente.Conta conta, UUID vinculo) {
        return abertura(conta, vinculo).links();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Abertura abertura(PortalCliente.Conta conta, UUID vinculo) {
        var area = portal.area(conta, vinculo);
        return new Abertura(area, links(area));
    }

    private Integracoes links(PortalCliente.Area area) {
        if (labBio == null || !area.labsDisponivel() || !unidadePiloto(area.contexto())) {
            return new Integracoes(null, null, false);
        }
        boolean podeLabBio = area.modulosLabs().stream().anyMatch(GestaoEmpresaService.MODULOS_PADRAO::contains);
        var temperatura = area.modulosLabs().contains("manutencao_temperaturas")
            ? labBio.resolve("temperatura").toString() : null;
        return new Integracoes(podeLabBio ? labBio.toString() : null, temperatura,
            area.modulosLabs().contains("integracao_cobas"));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Lote lote(PortalCliente.Conta conta, UUID vinculo) {
        if (!integracoes(conta, vinculo).cobas()) {
            throw new GestaoEmpresaService.Falha(HttpStatus.FORBIDDEN, "COBAS MIRA indisponível para este vínculo.");
        }
        return lote;
    }

    private boolean unidadePiloto(PortalCliente.Contexto contexto) {
        return db.sql("""
            SELECT EXISTS (
                SELECT FROM admin.organizacao o
                JOIN admin.unidade u ON u.organizacao_id=o.id AND u.principal AND u.ativa
                WHERE o.id=? AND o.endereco='bio-demo' AND (?::uuid IS NULL OR u.id=?)
            )
            """).params(contexto.organizacaoId(), contexto.unidadeId(), contexto.unidadeId())
               .query(Boolean.class).single();
    }
}
