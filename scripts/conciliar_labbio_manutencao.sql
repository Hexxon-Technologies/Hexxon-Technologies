-- Conferência somente leitura dos registros históricos de manutenção do LabBio.
WITH manutencoes AS (
    SELECT id, equipment, type, date, next_date, technician, notes, created_at
    FROM public.maintenance_records
)
-- RESULTADO
SELECT jsonb_build_object(
    'registros', (SELECT count(*) FROM manutencoes),
    'agendadas', (SELECT count(*) FROM manutencoes WHERE next_date IS NOT NULL AND next_date > date),
    'concluidas', (SELECT count(*) FROM manutencoes WHERE next_date IS NULL OR next_date <= date),
    'sem_equipamento', (SELECT count(*) FROM manutencoes WHERE nullif(trim(coalesce(equipment,'')),'') IS NULL),
    'primeira_data', (SELECT min(date) FROM manutencoes),
    'ultima_data', (SELECT max(date) FROM manutencoes)
) AS resumo;
