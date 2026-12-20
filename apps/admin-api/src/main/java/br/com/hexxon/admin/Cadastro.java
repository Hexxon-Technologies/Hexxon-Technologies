package br.com.hexxon.admin;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

record Cadastro(
        UUID pedidoId, String nome, String endereco, String tipo, String unidade, String responsavel,
        String cor, Boolean labs, String plano, Long mensalidadeCentavos, String projeto,
        Long criacaoCentavos, Long manutencaoCentavos) {

    private static String texto(String v, String campo) {
        if (v == null || v.isBlank() || v.strip().length() > 100 || v.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Revise o campo " + campo + " (1 a 100 caracteres).");
        }
        return v.strip();
    }

    private static long valor(Long v) {
        if (v == null || v < 0 || v > 100_000_000) {
            throw new IllegalArgumentException("Informe os valores em centavos, de zero a R$ 1.000.000.");
        }
        return v;
    }

    Cadastro validado() {
        if (pedidoId == null) throw new IllegalArgumentException("O pedido precisa de um identificador.");
        var slug = texto(endereco, "endereço").toLowerCase(Locale.ROOT);
        if (!slug.matches("[a-z0-9]([a-z0-9-]{0,37}[a-z0-9])?")
                || List.of("admin","www","app","api","labs").contains(slug)) {
            throw new IllegalArgumentException("Escolha outro endereço interno, com até 39 caracteres.");
        }
        if (!"empresa".equals(tipo) && !"autonomo".equals(tipo)) {
            throw new IllegalArgumentException("Escolha empresa ou autônomo.");
        }
        if (cor == null || !cor.matches("#[0-9a-fA-F]{6}")) {
            throw new IllegalArgumentException("Escolha a cor da empresa.");
        }
        if (labs == null || (!labs && projeto == null)) {
            throw new IllegalArgumentException("Selecione Labs, um projeto ou ambos.");
        }
        long mensal = valor(mensalidadeCentavos);
        long criacao = valor(criacaoCentavos);
        long manutencao = valor(manutencaoCentavos);
        if (labs && (plano == null || !List.of("mensalidade","parceria","teste").contains(plano))) {
            throw new IllegalArgumentException("Escolha o plano do Labs.");
        }
        if (!labs && plano != null) throw new IllegalArgumentException("Plano exige Labs.");
        if ("mensalidade".equals(plano) != (mensal > 0)) {
            throw new IllegalArgumentException("Somente o plano mensal exige e permite mensalidade positiva.");
        }
        if (projeto != null && !List.of("site","software").contains(projeto)) {
            throw new IllegalArgumentException("Projeto deve ser site ou software.");
        }
        if (projeto == null && (criacao != 0 || manutencao != 0)) {
            throw new IllegalArgumentException("Valores de criação e manutenção exigem um projeto.");
        }
        return new Cadastro(pedidoId, texto(nome,"nome"), slug, tipo, texto(unidade,"unidade"),
                texto(responsavel,"responsável"), cor.toLowerCase(Locale.ROOT), labs,
                plano, mensal, projeto, criacao, manutencao);
    }
}
