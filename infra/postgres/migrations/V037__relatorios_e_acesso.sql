-- V037: 7º modelo V2 de relatórios (Operacional de CQ) + recuperação de senha e controle de versão de sessões do portal (ACC-01).

ALTER TABLE labs.relatorio_v2
    DROP CONSTRAINT relatorio_v2_modelo_check,
    ADD CONSTRAINT relatorio_v2_modelo_check CHECK (modelo IN (
        'consolidado','cq_operacional','westgard_pos','reagentes_rastreabilidade',
        'manutencao_indicadores','temperatura_consolidado','pacote_regulatorio'
    ));

ALTER TABLE admin.conta_cliente
    ADD COLUMN versao integer NOT NULL DEFAULT 1 CHECK (versao >= 1);

CREATE TABLE admin.recuperacao_cliente (
    pessoa_id uuid PRIMARY KEY REFERENCES admin.pessoa,
    resumo varchar(64) NOT NULL UNIQUE,
    expira_em timestamptz NOT NULL
);
