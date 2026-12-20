package br.com.hexxon.admin;

import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;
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

    static String gerar(String prompt,int opcoes) {
        var args=new java.util.ArrayList<>(java.util.List.of("-m","chat.gguf",
            "-f","/dev/stdin","-no-cnv","--no-escape","--no-display-prompt","--no-warmup",
            "-t","2","-c","3072","-n","144","-ngl","0","--temp","0","--no-context-shift"));
        if (opcoes>0) {
            if (opcoes>9) throw indisponivel();
            // Só índices de evidências autorizadas, sem códigos ou nomes na linha de comando.
            args.add("--grammar");
            args.add("root ::= [1-"+opcoes+"]");
        }
        String texto=executar(prompt.getBytes(UTF_8),"llama-b13559/llama-completion",args.toArray(String[]::new));
        texto=texto.replace("[end of text]","").replaceAll("(?s)<think>.*?</think>","").strip();
        if (texto.isBlank() || texto.contains("<|") || texto.contains("<think") || texto.contains("://")
                || texto.matches("(?is).*(diagn[oó]stico do paciente|prescrev|libere|liberar resultados|senha|token).*"))
            throw indisponivel();
        return texto;
    }

    private static Falha indisponivel() {
        return new Falha(SERVICE_UNAVAILABLE,"Assistente indisponível. Tente novamente ou digite manualmente.");
    }

    // Um processo por consulta, sem herdar segredos nem compartilhar estado entre vínculos.
    private static String executar(byte[] entrada,String binario,String... argumentos) {
        if (!VAGA.tryAcquire()) throw new Falha(TOO_MANY_REQUESTS,"Assistente ocupado. Tente novamente em instantes.");
        try {
            var builder=new ProcessBuilder(RAIZ.resolve(binario).toString()).directory(RAIZ.toFile());
            builder.command().addAll(java.util.List.of(argumentos));
            builder.environment().clear();
            builder.environment().put("OMP_NUM_THREADS","2");
            builder.environment().put("OPENBLAS_NUM_THREADS","1");
            builder.environment().put("LANG","C.UTF-8");
            builder.environment().put("HOME",System.getProperty("user.home"));
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            var proc=builder.start();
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
