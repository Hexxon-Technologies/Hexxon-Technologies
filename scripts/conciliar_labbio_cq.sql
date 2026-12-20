-- Conferência somente leitura de Controle de Qualidade (Bioquímica e Coagulação) do LabBio.
WITH exames AS (
    SELECT id, name, area, unit, is_active, created_at, updated_at
    FROM public.qc_exams
),
referencias AS (
    SELECT id, exam_id, name, level, lot_number, manufacturer, target_value, target_sd,
           cv_max_threshold, valid_from, valid_until, is_active, notes, created_at, updated_at
    FROM public.qc_reference_values
),
leituras AS (
    SELECT id, reference_id, exam_name, area, date, level, lot_number, value,
           target_value, target_sd, cv, cv_limit, z_score, equipment, analyst,
           status, needs_calibration, created_at, updated_at
    FROM public.qc_records
),
violacoes AS (
    SELECT id, qc_record_id, rule, description, severity, created_at
    FROM public.westgard_violations
),
pos_calibracoes AS (
    SELECT id, qc_record_id, date, exam_name, original_value, original_cv,
           post_calibration_value, post_calibration_cv, target_value, analyst, notes, created_at
    FROM public.post_calibration_records
),
grupos_repetidos AS (
    SELECT reference_id, date, count(*) AS total
    FROM leituras
    WHERE reference_id IS NOT NULL AND date IS NOT NULL
    GROUP BY reference_id, date
    HAVING count(*) > 1
)
-- RESULTADO
SELECT jsonb_build_object(
    'exames', (SELECT count(*) FROM exames),
    'referencias', (SELECT count(*) FROM referencias),
    'leituras', (SELECT count(*) FROM leituras),
    'leituras_aptas', (SELECT count(*) FROM leituras l
        WHERE l.reference_id IS NOT NULL AND l.value IS NOT NULL AND l.date IS NOT NULL
          AND EXISTS (SELECT FROM referencias r WHERE r.id = l.reference_id)),
    'pendencias', (SELECT count(*) FROM leituras l
        WHERE l.reference_id IS NULL OR l.value IS NULL OR l.date IS NULL
          OR NOT EXISTS (SELECT FROM referencias r WHERE r.id = l.reference_id)),
    'grupos_repetidos', (SELECT count(*) FROM grupos_repetidos),
    'violacoes', (SELECT count(*) FROM violacoes),
    'pos_calibracoes', (SELECT count(*) FROM pos_calibracoes),
    'primeira_data', (SELECT min(date) FROM leituras),
    'ultima_data', (SELECT max(date) FROM leituras)
) AS resumo;
