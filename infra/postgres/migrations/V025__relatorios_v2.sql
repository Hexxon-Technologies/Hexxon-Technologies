-- Central de Relatórios V2 multiempresa da Plataforma Hexxon Labs.
-- Preserva PDF original imutável (SHA-256), trilha de assinatura interna com registro profissional,
-- etiquetas, verificação de integridade e bloqueio de cancelamento de relatórios já assinados.

CREATE TABLE labs.relatorio_v2 (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL REFERENCES admin.organizacao,
    unidade_id uuid NOT NULL,
    modelo varchar(40) NOT NULL CHECK (modelo IN (
        'consolidado','westgard_pos','reagentes_rastreabilidade',
        'manutencao_indicadores','temperatura_consolidado','pacote_regulatorio'
    )),
    titulo varchar(160) NOT NULL CHECK (btrim(titulo) <> ''),
    inicio date NOT NULL,
    fim date NOT NULL CHECK (fim >= inicio),
    etiqueta varchar(40) NOT NULL DEFAULT 'Sem etiqueta'
        CHECK (etiqueta IN ('Sem etiqueta','Rascunho','Revisão interna','Mensal','Auditoria')),
    estado varchar(20) NOT NULL DEFAULT 'Pendente'
        CHECK (estado IN ('Pendente','Assinado','Cancelado')),
    revisao integer NOT NULL DEFAULT 1 CHECK (revisao >= 1),
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    autor varchar(254) NOT NULL,
    resumo varchar(64) NOT NULL,
    arquivo bytea NOT NULL CHECK (octet_length(arquivo) > 0),
    criado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (organizacao_id, unidade_id, id),
    FOREIGN KEY (organizacao_id, unidade_id) REFERENCES admin.unidade(organizacao_id, id)
);

CREATE INDEX relatorio_v2_unidade_criado
    ON labs.relatorio_v2 (organizacao_id, unidade_id, criado_em DESC);

CREATE INDEX relatorio_v2_resumo
    ON labs.relatorio_v2 (organizacao_id, unidade_id, resumo);

CREATE TABLE labs.relatorio_v2_evento (
    relatorio_id uuid NOT NULL REFERENCES labs.relatorio_v2(id),
    revisao integer NOT NULL CHECK (revisao >= 1),
    acao varchar(20) NOT NULL CHECK (acao IN ('emitir','classificar','assinar','cancelar')),
    detalhe varchar(500) NOT NULL DEFAULT '',
    registro_profissional varchar(60) NOT NULL DEFAULT '',
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    nome varchar(160) NOT NULL,
    autor varchar(254) NOT NULL,
    papel varchar(40) NOT NULL,
    resumo varchar(64) NOT NULL,
    criado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (relatorio_id, revisao)
);
