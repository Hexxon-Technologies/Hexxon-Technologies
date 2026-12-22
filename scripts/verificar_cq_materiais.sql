-- Executar como responsável pela migração em uma cópia restaurada.
BEGIN READ ONLY;
SELECT r.organizacao_id,r.unidade_id,count(DISTINCT r.id) referencias,
       count(DISTINCT l.id) medicoes,count(l.id) revisoes,
       count(DISTINCT r.id) FILTER(WHERE material_id IS NULL) series_legadas,
       count(l.id) FILTER(WHERE l.cv_limite IS NULL AND r.limite IS NULL) sem_limite
  FROM labs.cq_referencia r LEFT JOIN labs.cq_leitura l ON l.referencia=r.id
 WHERE area='bioquimica' GROUP BY 1,2 ORDER BY 1,2;
SELECT e.unidade_id,e.id,e.nome,e.medida FROM labs.cq_exame e
 WHERE e.ativo AND NOT EXISTS(SELECT FROM labs.cq_codigo c WHERE c.exame=e.id AND c.inicio<=current_date
 AND (c.fim IS NULL OR c.fim>=current_date));
SELECT a.id,b.id FROM labs.cq_referencia a JOIN labs.cq_referencia b
 ON a.id<b.id AND a.material_id=b.material_id AND a.exame_id=b.exame_id
 AND daterange(a.inicio,a.fim,'[]') && daterange(b.inicio,b.fim,'[]');
SELECT r.unidade_id,count(*) FILTER (WHERE l.cv_limite IS DISTINCT FROM
 CASE WHEN (o.original->>'cv_limit') ~ '^[0-9]{1,10}([.][0-9]{1,8})?$'
 THEN (o.original->>'cv_limit')::numeric END) AS divergencias_importadas
 FROM labs.cq_leitura_labbio o JOIN labs.cq_leitura l ON l.id=o.leitura_id AND l.revisao=1
 JOIN labs.cq_referencia r ON r.id=l.referencia AND r.area='bioquimica' GROUP BY 1;
SELECT maquina_id, data_rotina, status, intermediario,count(*) linhas,count(cq_leitura_id) enviadas
 FROM labs.interfaceamento_resultado WHERE tipo='CQ' GROUP BY 1,2,3,4;
ROLLBACK;
