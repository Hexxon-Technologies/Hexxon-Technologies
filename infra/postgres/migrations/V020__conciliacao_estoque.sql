ALTER TABLE admin.permissao_organizacao
    DROP CONSTRAINT permissao_organizacao_permissao_check,
    ADD CONSTRAINT permissao_organizacao_permissao_check CHECK (permissao IN (
        'gerir_equipe_unidades','configurar_marca_dominios','operar_qualidade_estoque','conciliar_estoque',
        'conferir_liberar_resultados','lancar_atendimento_recepcao','consultar_financeiro_faturamento',
        'consultar_cq','registrar_cq','corrigir_cq','importar_cq','anular_cq'
    ));

-- Uma decisão por lote original. A posição de corte continua intocada para validar recargas.
CREATE TABLE labs.conciliacao_estoque (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    registro_id uuid NOT NULL UNIQUE,
    envio uuid NOT NULL UNIQUE REFERENCES labs.movimento(envio),
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    justificativa text NOT NULL CHECK (length(trim(justificativa)) BETWEEN 1 AND 240),
    instante timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(organizacao_id,unidade_id,origem_id),
    FOREIGN KEY(organizacao_id,unidade_id,origem_id)
      REFERENCES labs.estoque_labbio(organizacao_id,unidade_id,origem_id),
    FOREIGN KEY(organizacao_id,unidade_id,registro_id)
      REFERENCES labs.registro(organizacao_id,unidade_id,id)
);

CREATE OR REPLACE VIEW labs.pendencias_estoque AS
SELECT l.organizacao_id,l.unidade_id,original->>'name' nome,original->>'lot_number' codigo,
       original->>'manufacturer' fabricante,array_to_string(pendencias,',') motivos,
       l.origem_id, original->>'category' categoria,original->>'storage_temp' temperatura,
       original->>'location' localizacao,original->>'supplier' fornecedor,
       (original->>'received_date')::date recebimento,(original->>'opened_date')::date abertura,
       (original->>'expiry_date')::date prazo,(original->>'units_in_stock')::integer saldo,
       (original->>'units_in_use')::integer em_uso,
       (original->>'archived_at' IS NOT NULL OR coalesce(original->>'status','')='inativo') arquivado,
       original->>'status' situacao,l.corte
FROM labs.estoque_labbio l LEFT JOIN labs.conciliacao_estoque c USING(organizacao_id,unidade_id,origem_id)
WHERE l.registro_id IS NULL AND c.registro_id IS NULL;

-- Preserva eventos com quantidade ilegível sem convertê-los em lançamentos de saldo.
CREATE OR REPLACE VIEW labs.historico_estoque AS
SELECT l.organizacao_id,l.unidade_id,coalesce(l.registro_id,c.registro_id) registro_id,m.origem_id,
       CASE m.original->>'type' WHEN 'ABERTURA' THEN 'abrir' WHEN 'FECHAMENTO' THEN 'fechar'
            ELSE lower(m.original->>'type') END acao,
       CASE WHEN (m.original->>'quantity') ~ '^[0-9]{1,9}([.]0+)?$'
            THEN (m.original->>'quantity')::numeric::integer END quantidade,
       m.original->>'responsible' autor,(m.original->>'created_at')::timestamptz instante,
       (m.original->>'event_date')::date data,m.original->>'reason' motivo,m.original->>'notes' nota,
       coalesce((m.original->>'previous_units_in_stock')::integer,
                CASE WHEN (m.original->>'previous_stock') ~ '^[0-9]{1,9}([.]0+)?$'
                     THEN (m.original->>'previous_stock')::numeric::integer END) antes_fechadas,
       (m.original->>'previous_units_in_use')::integer antes_abertas
FROM labs.estoque_labbio l JOIN labs.movimento_labbio m ON
  (m.organizacao_id,m.unidade_id,m.lote_origem)=(l.organizacao_id,l.unidade_id,l.origem_id)
LEFT JOIN labs.conciliacao_estoque c ON
  (c.organizacao_id,c.unidade_id,c.origem_id)=(l.organizacao_id,l.unidade_id,l.origem_id)
WHERE coalesce(l.registro_id,c.registro_id) IS NOT NULL;
