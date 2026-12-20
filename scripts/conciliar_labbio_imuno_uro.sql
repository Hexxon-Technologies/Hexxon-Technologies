-- Conferência somente leitura de Imunologia (rodadas + legado) e Uroanálise (tira + sedimento) do LabBio.
WITH imuno_conjuntos AS (
    SELECT id, analito, manufacturer, lot_number, valid_until, is_active, created_at, updated_at
    FROM public.immunology_control_sets
),
imuno_itens AS (
    SELECT id, control_set_id, name, expected_result, display_order
    FROM public.immunology_control_items
),
imuno_rodadas AS (
    SELECT id, control_set_id, data_medicao, analito_snapshot, manufacturer_snapshot,
           lot_number_snapshot, valid_until_snapshot, status, analyst, notes, created_at
    FROM public.immunology_qc_runs
),
imuno_resultados AS (
    SELECT id, run_id, control_item_id, control_name_snapshot, expected_result_snapshot,
           observed_result, status, display_order
    FROM public.immunology_qc_run_results
),
imuno_legado AS (
    SELECT id, reference_id, exam_name, area, date, level, lot_number, value,
           target_value, target_sd, cv, cv_limit, z_score, equipment, analyst,
           status, needs_calibration, created_at
    FROM public.qc_records
    WHERE lower(translate(coalesce(area,''), 'ÁÀÃÂÄÉÈÊËÍÌÎÏÓÒÔÕÖÚÙÛÜÇ', 'áàãâäéèêëíìîïóòôõöúùûüç')) LIKE 'imuno%'
),
uro_conjuntos AS (
    SELECT id, control_lot_number, manufacturer, valid_until,
           expected_ph_min, expected_ph_max, expected_density_min, expected_density_max,
           expected_proteins, expected_glucose, expected_ketones, expected_blood,
           expected_urobilinogen, expected_nitrite, expected_bilirubin, expected_leukocytes,
           is_active, created_at, updated_at
    FROM public.uro_strip_control_sets
),
uro_tiras AS (
    SELECT id, control_set_id, data_medicao, control_lot_snapshot, control_valid_until_snapshot,
           reagent_lot_id, reagent_label_snapshot, reagent_manufacturer_snapshot,
           reagent_lot_number_snapshot, reagent_valid_until_snapshot,
           measured_ph, status_ph, measured_density, status_density,
           measured_proteins, status_proteins, measured_glucose, status_glucose,
           measured_ketones, status_ketones, measured_blood, status_blood,
           measured_urobilinogen, status_urobilinogen, measured_nitrite, status_nitrite,
           status_geral, corrective_action, analyst, notes, created_at
    FROM public.uro_strip_qc_runs
),
uro_sedimentos AS (
    SELECT id, data_medicao, patient_code, analyst1_name, analyst2_name,
           leukocytes_a1, leukocytes_a2, leukocytes_cv, status_leukocytes,
           erythrocytes_a1, erythrocytes_a2, erythrocytes_cv, status_erythrocytes,
           bacteria_a1, bacteria_a2, status_bacteria,
           epithelial_cells_a1, epithelial_cells_a2, status_epithelial_cells,
           mucus_threads_a1, mucus_threads_a2, status_mucus_threads,
           crystals_a1, crystals_a2, status_crystals,
           others_a1, others_a2, status_others,
           status_geral, corrective_action, notes, created_at
    FROM public.uro_sediment_qc_runs
)
-- RESULTADO
SELECT jsonb_build_object(
    'imuno_conjuntos', (SELECT count(*) FROM imuno_conjuntos),
    'imuno_itens', (SELECT count(*) FROM imuno_itens),
    'imuno_rodadas', (SELECT count(*) FROM imuno_rodadas),
    'imuno_resultados', (SELECT count(*) FROM imuno_resultados),
    'imuno_legado', (SELECT count(*) FROM imuno_legado),
    'uro_conjuntos', (SELECT count(*) FROM uro_conjuntos),
    'uro_tiras', (SELECT count(*) FROM uro_tiras),
    'uro_sedimentos', (SELECT count(*) FROM uro_sedimentos)
) AS resumo;
