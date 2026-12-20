-- O saldo da V007 representa unidades fechadas. As unidades em uso são independentes.
ALTER TABLE labs.registro
    DROP CONSTRAINT registro_nome_check,
    DROP CONSTRAINT registro_codigo_check,
    ADD CONSTRAINT registro_nome_check CHECK (length(nome) BETWEEN 1 AND (CASE WHEN rotina='reagentes' THEN 255 ELSE 100 END)),
    ADD CONSTRAINT registro_codigo_check CHECK (length(codigo) BETWEEN 1 AND (CASE WHEN rotina='reagentes' THEN 255 ELSE 60 END)),
    ADD COLUMN em_uso integer NOT NULL DEFAULT 0 CHECK (em_uso BETWEEN 0 AND 100000000),
    ADD COLUMN fabricante varchar(128) NOT NULL DEFAULT '',
    ADD COLUMN categoria varchar(40) NOT NULL DEFAULT '',
    ADD COLUMN temperatura varchar(40) NOT NULL DEFAULT '',
    ADD COLUMN localizacao varchar(128) NOT NULL DEFAULT '',
    ADD COLUMN fornecedor varchar(128) NOT NULL DEFAULT '',
    ADD COLUMN recebimento date,
    ADD COLUMN abertura date,
    ADD CONSTRAINT lote_datas CHECK (recebimento<=prazo AND abertura<=prazo AND recebimento<=abertura),
    ADD CONSTRAINT lote_em_uso CHECK (em_uso=0 OR (rotina='reagentes' AND abertura IS NOT NULL));

-- Fabricantes diferentes podem usar a mesma numeração de lote para a mesma etiqueta.
DROP INDEX labs.registro_codigo;
CREATE UNIQUE INDEX registro_codigo ON labs.registro
    (unidade_id,rotina,upper(codigo),upper(nome),upper(fabricante));

ALTER TABLE labs.movimento
    DROP CONSTRAINT movimento_acao_check,
    ADD CONSTRAINT movimento_acao_check CHECK (acao IN
        ('criar','entrada','saida','encerrar','reabrir','agendar','editar','abrir','fechar','consumo','ajuste','estornar')),
    ADD COLUMN data date,
    ADD COLUMN motivo text CHECK (motivo IN ('CONTAGEM_FISICA','QUEBRA','CONTAMINACAO','CORRECAO',
        'VENCIMENTO','REVERSAO_ABERTURA','OUTRO')),
    ADD COLUMN estorno_de bigint,
    ADD COLUMN saldo integer CHECK (saldo BETWEEN 0 AND 100000000),
    ADD COLUMN em_uso integer CHECK (em_uso BETWEEN 0 AND 100000000),
    ADD COLUMN abertura date,
    ADD COLUMN cadastro jsonb,
    ADD CONSTRAINT estorno_origem FOREIGN KEY (registro_id,estorno_de) REFERENCES labs.movimento(registro_id,revisao),
    ADD CONSTRAINT estorno_unico UNIQUE (registro_id,estorno_de),
    ADD CONSTRAINT estorno_valido CHECK ((acao='estornar')=(estorno_de IS NOT NULL) AND estorno_de<revisao),
    ADD CONSTRAINT ajuste_justificado CHECK ((acao<>'estornar' OR btrim(nota)<>'') AND (acao<>'ajuste' OR motivo IS NOT NULL));

-- As quantidades antigas já têm sinal. Preservar a data desconhecida do evento,
-- o instante gravado e a autoria. Nenhuma revisão nova é criada na conversão.
WITH anteriores AS (
    SELECT m.envio, sum(m.quantidade) OVER (PARTITION BY m.registro_id ORDER BY m.revisao) AS saldo
    FROM labs.movimento m
    JOIN labs.registro r ON r.id=m.registro_id
    WHERE r.rotina='reagentes'
)
UPDATE labs.movimento m SET saldo=a.saldo, em_uso=0
FROM anteriores a WHERE a.envio=m.envio;
