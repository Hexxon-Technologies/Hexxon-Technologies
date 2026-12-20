-- O histórico do LabBio é evidência do corte, nunca uma segunda baixa de estoque.
ALTER TABLE labs.registro ADD CONSTRAINT registro_escopo UNIQUE(organizacao_id,unidade_id,id);
ALTER TABLE labs.movimento DROP CONSTRAINT movimento_acao_check,
    ADD CONSTRAINT movimento_acao_check CHECK (acao IN
      ('criar','entrada','saida','encerrar','reabrir','agendar','editar','abrir','fechar','consumo','ajuste','estornar','importar'));

CREATE TABLE labs.estoque_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    registro_id uuid UNIQUE,
    corte timestamptz NOT NULL,
    importado_em timestamptz NOT NULL DEFAULT now(),
    importado_por uuid NOT NULL REFERENCES admin.vinculo,
    original jsonb NOT NULL CHECK (jsonb_typeof(original)='object' AND original ? 'id' AND (original->>'id')::uuid=origem_id),
    pendencias text[] NOT NULL,
    PRIMARY KEY(organizacao_id,unidade_id,origem_id),
    FOREIGN KEY(organizacao_id,unidade_id) REFERENCES admin.unidade(organizacao_id,id),
    FOREIGN KEY(organizacao_id,unidade_id,registro_id) REFERENCES labs.registro(organizacao_id,unidade_id,id),
    CHECK ((registro_id IS NULL)=(cardinality(pendencias)>0))
);

CREATE TABLE labs.movimento_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    lote_origem uuid NOT NULL,
    original jsonb NOT NULL CHECK (jsonb_typeof(original)='object' AND original ?& ARRAY['id','reagent_lot_id']
      AND (original->>'id')::uuid=origem_id AND (original->>'reagent_lot_id')::uuid=lote_origem),
    PRIMARY KEY(organizacao_id,unidade_id,origem_id),
    FOREIGN KEY(organizacao_id,unidade_id,lote_origem)
      REFERENCES labs.estoque_labbio(organizacao_id,unidade_id,origem_id)
);
CREATE INDEX movimento_labbio_lote ON labs.movimento_labbio(organizacao_id,unidade_id,lote_origem);

-- A conta da aplicação só recebe as projeções necessárias ao portal.
CREATE VIEW labs.pendencias_estoque AS
SELECT organizacao_id,unidade_id,original->>'name' nome,original->>'lot_number' codigo,
       original->>'manufacturer' fabricante,array_to_string(pendencias,',') motivos
FROM labs.estoque_labbio WHERE registro_id IS NULL;

CREATE VIEW labs.historico_estoque AS
SELECT l.organizacao_id,l.unidade_id,l.registro_id,m.origem_id,
       CASE m.original->>'type' WHEN 'ABERTURA' THEN 'abrir' WHEN 'FECHAMENTO' THEN 'fechar'
            ELSE lower(m.original->>'type') END acao,
       (m.original->>'quantity')::numeric::integer quantidade,
       m.original->>'responsible' autor,(m.original->>'created_at')::timestamptz instante,
       (m.original->>'event_date')::date data,m.original->>'reason' motivo,m.original->>'notes' nota,
       coalesce((m.original->>'previous_units_in_stock')::integer,
                (m.original->>'previous_stock')::numeric::integer) antes_fechadas,
       (m.original->>'previous_units_in_use')::integer antes_abertas
FROM labs.estoque_labbio l JOIN labs.movimento_labbio m ON
  (m.organizacao_id,m.unidade_id,m.lote_origem)=(l.organizacao_id,l.unidade_id,l.origem_id)
WHERE l.registro_id IS NOT NULL;
