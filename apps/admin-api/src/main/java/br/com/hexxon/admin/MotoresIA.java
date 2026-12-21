package br.com.hexxon.admin;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static br.com.hexxon.admin.GestaoEmpresaService.Falha;
import static org.springframework.http.HttpStatus.*;

final class MotoresIA {
    private MotoresIA() {}
    private static final Path RAIZ=Path.of(System.getenv().getOrDefault("HX_IA_DIR","/opt/hexxon/ia")).toAbsolutePath();
    private static final Semaphore VAGA=new Semaphore(1);

    static String transcrever(byte[] pcm) {
        if (pcm==null || pcm.length<11200 || pcm.length>480000 || pcm.length%2!=0)
            throw new Falha(BAD_REQUEST,"Grave entre 1 e 15 segundos.");
        return executar(pcm,"py/bin/python3","-I","voz.py");
    }

    static boolean proibido(String texto) {
        return texto==null || texto.isBlank() || texto.contains("<|") || texto.contains("<think") || texto.contains("://")
            || texto.matches("(?is).*(diagn[oó]stico do paciente|prescrev|libere|liberar resultados|senha|token).*");
    }

    static String limpar(String bruto) {
        return bruto.replace("[end of text]","").replaceAll("(?s)<think>.*?</think>","").strip();
    }

    static String gerar(String prompt,int opcoes) {
        var args=argumentosGeracao(opcoes);
        String texto=limpar(executar(prompt.getBytes(UTF_8),"llama-b13559/llama-completion",args));
        if (proibido(texto)) throw indisponivel();
        return texto;
    }

    static String gerarStream(String prompt,Consumer<String> onDelta,BooleanSupplier cancelado) {
        if (!VAGA.tryAcquire()) throw new Falha(TOO_MANY_REQUESTS,"Assistente ocupado. Tente novamente em instantes.");
        Process proc=null;
        try {
            proc=iniciar("llama-b13559/llama-completion",argumentosGeracao(0));
            final Process ativo=proc;
            var tarefa=new FutureTask<>(()->{
                try (var out=ativo.getOutputStream()) { out.write(prompt.getBytes(UTF_8)); }
                var acumulado=new StringBuilder();
                var emitido=new StringBuilder();
                try (var reader=new InputStreamReader(ativo.getInputStream(),UTF_8)) {
                    char[] buf=new char[64];
                    int lidos;
                    while ((lidos=reader.read(buf))!=-1) {
                        if (cancelado.getAsBoolean()) {
                            ativo.destroyForcibly();
                            return emitido.toString();
                        }
                        acumulado.append(buf,0,lidos);
                        if (acumulado.length()>8192) throw new IOException();
                        String atual=acumulado.toString();
                        if (atual.contains("<think") && !atual.contains("</think>")) continue;
                        String limpo=atual.replace("[end of text]","").replaceAll("(?s)<think>.*?</think>","").stripLeading();
                        int fimSeguro=limpo.length()-24;
                        if (fimSeguro>emitido.length()) {
                            int corte=limpo.lastIndexOf(' ',fimSeguro);
                            if (corte>emitido.length()) {
                                String parcial=limpo.substring(0,corte+1);
                                if (proibido(parcial.strip())) throw new IOException();
                                String delta=parcial.substring(emitido.length());
                                if (!delta.isEmpty()) {
                                    onDelta.accept(delta);
                                    emitido.append(delta);
                                }
                            }
                        }
                    }
                    if (cancelado.getAsBoolean()) return emitido.toString();
                    if (ativo.waitFor()!=0) throw new IOException();
                    String finalLimpo=limpar(acumulado.toString());
                    if (proibido(finalLimpo)) throw new IOException();
                    if (finalLimpo.length()>emitido.length() && finalLimpo.startsWith(emitido.toString())) {
                        onDelta.accept(finalLimpo.substring(emitido.length()));
                    } else if (emitido.isEmpty()) {
                        onDelta.accept(finalLimpo);
                    }
                    return finalLimpo;
                }
            });
            Thread.startVirtualThread(tarefa);
            return tarefa.get(40,TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw indisponivel();
        } catch (IOException | ExecutionException | TimeoutException ex) {
            throw indisponivel();
        } finally {
            if (proc!=null && proc.isAlive()) proc.destroyForcibly();
            VAGA.release();
        }
    }

    static List<String> fatiar(String texto) {
        if (texto==null || texto.isEmpty()) return List.of();
        var partes=new ArrayList<String>();
        int i=0,n=texto.length();
        while (i<n) {
            int fim=Math.min(n,i+36);
            if (fim<n) {
                int quebra=texto.indexOf('\n',i);
                if (quebra>=i && quebra<fim) fim=quebra+1;
                else {
                    int esp=texto.lastIndexOf(' ',fim);
                    if (esp>i+10) fim=esp+1;
                }
            }
            partes.add(texto.substring(i,fim));
            i=fim;
        }
        return partes;
    }

    static void transmitirTexto(String texto,Consumer<String> onDelta,BooleanSupplier cancelado) {
        for (String parte:fatiar(texto)) {
            if (cancelado.getAsBoolean()) return;
            onDelta.accept(parte);
        }
    }

    private static String[] argumentosGeracao(int opcoes) {
        var args=new ArrayList<>(List.of("-m","chat.gguf",
            "-f","/dev/stdin","-no-cnv","--no-escape","--no-display-prompt","--no-warmup",
            "-t","2","-c","3072","-n","144","-ngl","0","--temp","0","--no-context-shift"));
        if (opcoes>0) {
            if (opcoes>9) throw indisponivel();
            // Só índices de evidências autorizadas, sem códigos ou nomes na linha de comando.
            args.add("--grammar");
            args.add("root ::= [1-"+opcoes+"]");
        }
        return args.toArray(String[]::new);
    }

    private static Falha indisponivel() {
        return new Falha(SERVICE_UNAVAILABLE,"Assistente indisponível. Tente novamente ou digite manualmente.");
    }

    private static Process iniciar(String binario,String... argumentos) throws IOException {
        var builder=new ProcessBuilder(RAIZ.resolve(binario).toString()).directory(RAIZ.toFile());
        builder.command().addAll(List.of(argumentos));
        builder.environment().clear();
        builder.environment().put("OMP_NUM_THREADS","2");
        builder.environment().put("OPENBLAS_NUM_THREADS","1");
        builder.environment().put("LANG","C.UTF-8");
        builder.environment().put("HOME",System.getProperty("user.home"));
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        return builder.start();
    }

    // Um processo por consulta, sem herdar segredos nem compartilhar estado entre vínculos.
    private static String executar(byte[] entrada,String binario,String... argumentos) {
        if (!VAGA.tryAcquire()) throw new Falha(TOO_MANY_REQUESTS,"Assistente ocupado. Tente novamente em instantes.");
        try {
            var proc=iniciar(binario,argumentos);
            try {
                var tarefa=new FutureTask<>(()->{
                    try (var out=proc.getOutputStream()) { out.write(entrada); }
                    try (var in=proc.getInputStream()) {
                        byte[] saida=in.readNBytes(8193);
                        if (saida.length>8192 || proc.waitFor()!=0) throw new IOException();
                        return new String(saida,UTF_8).strip();
                    }
                });
                Thread.startVirtualThread(tarefa);
                return tarefa.get(40,TimeUnit.SECONDS);
            } finally {
                if (proc.isAlive()) proc.destroyForcibly();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw indisponivel();
        } catch (IOException | ExecutionException | TimeoutException ex) {
            throw indisponivel();
        } finally { VAGA.release(); }
    }
}
