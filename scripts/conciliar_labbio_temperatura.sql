-- Conferência somente leitura dos pontos, medições e fotos de Temperatura do LabBio.
WITH pontos AS (
    SELECT id, name, code, category, area, min_temp_target, max_temp_target,
           min_humidity_target, max_humidity_target, thermometer_code,
           calibration_cert_number, calibration_due_date, frequency, active, notes
    FROM public.temperature_locations
),
medicoes AS (
    SELECT id, location_id, date, time, period, temp_current, temp_max, temp_min,
           temp_max_in, temp_min_in, humidity, status, responsible, action_taken, notes,
           photo_url, photo_filename, photo_min_url, photo_min_filename, created_at
    FROM public.temperature_records
)
-- RESULTADO
SELECT jsonb_build_object(
    'pontos', (SELECT count(*) FROM pontos),
    'pontos_ativos', (SELECT count(*) FROM pontos WHERE active),
    'medicoes', (SELECT count(*) FROM medicoes),
    'nao_conformes', (SELECT count(*) FROM medicoes WHERE upper(coalesce(status,'')) = 'NAO_CONFORME'),
    'fotos_max', (SELECT count(*) FROM medicoes WHERE nullif(trim(coalesce(photo_url,'')), '') IS NOT NULL),
    'fotos_min', (SELECT count(*) FROM medicoes WHERE nullif(trim(coalesce(photo_min_url,'')), '') IS NOT NULL),
    'orfaos', (SELECT count(*) FROM medicoes m WHERE NOT EXISTS (SELECT FROM pontos p WHERE p.id = m.location_id)),
    'primeira_data', (SELECT min(date) FROM medicoes),
    'ultima_data', (SELECT max(date) FROM medicoes)
) AS resumo;
