-- As permissões por ação são independentes da operação de estoque e manutenção.
ALTER TABLE admin.permissao_organizacao
    DROP CONSTRAINT permissao_organizacao_permissao_check,
    ADD CONSTRAINT permissao_organizacao_permissao_check CHECK (permissao IN (
        'gerir_equipe_unidades','configurar_marca_dominios','operar_qualidade_estoque',
        'conferir_liberar_resultados','lancar_atendimento_recepcao','consultar_financeiro_faturamento',
        'consultar_cq','registrar_cq','corrigir_cq','importar_cq','anular_cq'
    ));

CREATE TABLE labs.cq_importacao (
    id uuid PRIMARY KEY,
    referencia uuid NOT NULL REFERENCES labs.cq_referencia,
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    instante timestamptz NOT NULL DEFAULT clock_timestamp(),
    arquivo text NOT NULL CHECK (length(arquivo) BETWEEN 1 AND 255),
    total integer NOT NULL CHECK (total BETWEEN 1 AND 500),
    incluidos integer NOT NULL,
    linha_erro integer,
    erro text,
    UNIQUE (id,referencia),
    CHECK ((incluidos=total AND linha_erro IS NULL AND erro IS NULL)
        OR (incluidos=0 AND linha_erro IS NOT NULL AND linha_erro BETWEEN 1 AND total AND erro IS NOT NULL))
);
CREATE INDEX cq_importacoes_serie ON labs.cq_importacao(referencia,instante DESC);

ALTER TABLE labs.cq_leitura
    ADD COLUMN anulada boolean NOT NULL DEFAULT false,
    ADD COLUMN importacao_id uuid,
    ADD CONSTRAINT cq_anulacao_justificada CHECK (
        NOT anulada OR (revisao>1 AND grupo IS NULL AND btrim(motivo)<>'')
    ),
    ADD FOREIGN KEY (importacao_id,referencia) REFERENCES labs.cq_importacao(id,referencia)
        DEFERRABLE INITIALLY DEFERRED;
