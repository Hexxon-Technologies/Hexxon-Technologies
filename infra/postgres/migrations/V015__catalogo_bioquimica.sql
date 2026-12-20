-- O nome de exibição e a unidade de medida continuam preservados em cada referência.
CREATE FUNCTION labs.cq_chave(text) RETURNS text
LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE AS $$
    SELECT translate(lower(btrim(regexp_replace(normalize($1), '[[:space:]]+', ' ', 'g'))),
                     'ÁÀÃÂÄÉÈÊËÍÌÎÏÓÒÔÕÖÚÙÛÜÇÑ', 'áàãâäéèêëíìîïóòôõöúùûüçñ')
$$;

CREATE TABLE labs.cq_exame (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    nome text NOT NULL CHECK (labs.cq_chave(nome)<>''),
    chave text GENERATED ALWAYS AS (labs.cq_chave(nome)) STORED,
    medida text NOT NULL,
    ativo boolean NOT NULL DEFAULT true,
    revisao integer NOT NULL DEFAULT 1 CHECK (revisao>0),
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    atualizado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (organizacao_id,unidade_id,chave,medida),
    UNIQUE (organizacao_id,unidade_id,id),
    FOREIGN KEY (organizacao_id,unidade_id) REFERENCES admin.unidade(organizacao_id,id)
);

-- Mesma grafia normalizada com medidas diferentes exige conferência, nunca conversão.
INSERT INTO labs.cq_exame(organizacao_id,unidade_id,nome,medida,vinculo_id,atualizado_em)
SELECT DISTINCT ON (organizacao_id,unidade_id,labs.cq_chave(nome),medida)
    organizacao_id,unidade_id,nome,medida,vinculo_id,criada_em
FROM labs.cq_referencia WHERE area='bioquimica'
ORDER BY organizacao_id,unidade_id,labs.cq_chave(nome),medida,criada_em,id;

ALTER TABLE labs.cq_referencia ADD COLUMN exame_id uuid,
    ADD FOREIGN KEY (organizacao_id,unidade_id,exame_id)
        REFERENCES labs.cq_exame(organizacao_id,unidade_id,id);

UPDATE labs.cq_referencia r SET exame_id=e.id FROM labs.cq_exame e
WHERE r.area='bioquimica' AND r.organizacao_id=e.organizacao_id AND r.unidade_id=e.unidade_id
  AND labs.cq_chave(r.nome)=e.chave AND r.medida=e.medida;

ALTER TABLE labs.cq_referencia ADD CHECK ((area='bioquimica')=(exame_id IS NOT NULL));
CREATE INDEX cq_vigencia ON labs.cq_referencia(exame_id,labs.cq_chave(nivel),inicio,fim)
    WHERE exame_id IS NOT NULL;

-- NULL identifica versões anteriores à gravação dos sinais. Vazio indica avaliação sem sinal.
ALTER TABLE labs.cq_leitura ADD COLUMN sinais_gravados text;
CREATE INDEX cq_ordem_original ON labs.cq_leitura(referencia,data,instante,id) WHERE revisao=1;
