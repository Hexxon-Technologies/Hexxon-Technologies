-- A chave do pedido é reservada antes de compor a nova organização.
-- O vínculo precisa estar resolvido até o commit, inclusive em projeto avulso.
CREATE TABLE admin.pedido_cadastro (
    pedido_id uuid PRIMARY KEY,
    organizacao_id uuid NOT NULL UNIQUE REFERENCES admin.organizacao DEFERRABLE INITIALLY DEFERRED,
    dados jsonb NOT NULL,
    criado_em timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE admin.pessoa ADD COLUMN nome text;

CREATE VIEW admin.resumo_empresa AS
SELECT o.id, o.nome, o.endereco, o.tipo, p.situacao, p.mensalidade_centavos,
       m.cor, dono.unidade, dono.responsavel, a.plano, i.situacao AS implantacao,
       coalesce(a.mensalidade_centavos,0) AS valor_plano_centavos,
       i.id IS NOT NULL AS labs,
       servico.tipo AS projeto, coalesce(servico.criacao_centavos,0) AS criacao_centavos,
       coalesce(servico.manutencao_centavos,0) AS manutencao_centavos
FROM admin.organizacao o
JOIN admin.painel p USING (endereco)
LEFT JOIN admin.marca m ON m.organizacao_id=o.id
LEFT JOIN admin.assinatura a ON a.organizacao_id=o.id AND a.situacao<>'encerrada'
LEFT JOIN admin.implantacao i ON i.assinatura_id=a.id AND i.produto='labs'
LEFT JOIN LATERAL (
    SELECT u.nome AS unidade, coalesce(res.nome, res.identidade) AS responsavel
    FROM admin.vinculo v
    JOIN admin.pessoa res ON res.id=v.pessoa_id
    LEFT JOIN admin.unidade u ON u.id=v.unidade_id
    WHERE v.organizacao_id=o.id AND v.papel='administrador' AND v.ativo
    ORDER BY v.id LIMIT 1
) dono ON true
LEFT JOIN LATERAL (
    SELECT s.tipo, s.criacao_centavos, s.manutencao_centavos
    FROM admin.projeto_avulso s
    WHERE s.organizacao_id=o.id
    ORDER BY s.id LIMIT 1
) servico ON true;
