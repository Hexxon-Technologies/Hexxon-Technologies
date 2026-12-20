-- Cada ficha preserva a agenda V007. Uma conclusão antiga não informa a data real.
ALTER TABLE labs.registro
    ADD COLUMN modelo varchar(100) NOT NULL DEFAULT '',
    ADD COLUMN serie varchar(100) NOT NULL DEFAULT '',
    ADD COLUMN manutencao_tipo varchar(24) NOT NULL DEFAULT 'Não informado'
        CHECK (manutencao_tipo IN ('Não informado','Preventiva','Corretiva','Calibração')),
    ADD COLUMN manutencao_tecnico varchar(100) NOT NULL DEFAULT '',
    ADD COLUMN manutencao_data date,
    ADD COLUMN manutencao_anulada boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT manutencao_anulada_encerrada CHECK (NOT manutencao_anulada OR (rotina='equipamentos' AND encerrado)),
    ADD CONSTRAINT manutencao_prazo CHECK (manutencao_data IS NULL OR (rotina='equipamentos' AND (encerrado OR prazo>manutencao_data)));

ALTER TABLE labs.movimento DROP CONSTRAINT movimento_acao_check,
    ADD CONSTRAINT movimento_acao_check CHECK (acao IN
      ('criar','entrada','saida','encerrar','reabrir','agendar','editar','abrir','fechar','consumo','ajuste','estornar','importar',
       'cancelar','restaurar')),
    ADD CONSTRAINT manutencao_justificada CHECK (acao NOT IN ('cancelar','restaurar') OR btrim(nota)<>'');
