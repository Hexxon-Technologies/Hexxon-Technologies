package br.com.hexxon.admin;

import br.com.hexxon.admin.GestaoEmpresaService.Falha;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import static org.springframework.http.HttpStatus.*;

final class LeitorVisor {
    private LeitorVisor() {}
    private static final Semaphore VAGAS=new Semaphore(2);
    private static final Pattern HORA=Pattern.compile("(?<![0-9])([01]?[0-9]|2[0-3]):([0-5][0-9])(?![0-9])");
    private static final Pattern VALOR=Pattern.compile("(?<![0-9.,:/])([-+]?[0-9]{1,3}(?:[.,][0-9]{1,2})?)(?![0-9.,:/])");
    record Imagem(UUID unidade,UUID ponto,String lado,int largura,int altura,byte[] pixels) {}
    record Candidato(String campo,String valor) {}

    record Resultado(List<Candidato> sugestoes,boolean divergencia) {}

    static Resultado ler(Imagem img) {
        if (img.largura()<16 || img.largura()>1800 || img.altura()<16 || img.altura()>1800
                || img.pixels()==null || img.pixels().length!=img.largura()*img.altura()
                || img.pixels().length>1800000 || !("max".equals(img.lado()) || "min".equals(img.lado())))
            throw new Falha(BAD_REQUEST,"Confira a imagem selecionada.");
        if (!VAGAS.tryAcquire()) throw new Falha(TOO_MANY_REQUESTS,"Leitor ocupado. Tente novamente ou digite os valores.");
        try {
            long prazo=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
            var original=reconhecer(img,prazo);
            if (original.isEmpty()) return new Resultado(List.of(),false);
            // Uma mudança de escala pode revelar confusões entre dígitos ou sinais.
            int w=img.largura()/2,h=img.altura()/2;
            byte[] reduzida=new byte[w*h];
            for (int y=0;y<h;y++)
                for (int x=0;x<w;x++)
                    reduzida[y*w+x]=img.pixels()[2*(y*img.largura()+x)];
            var menor=new Imagem(img.unidade(),img.ponto(),img.lado(),w,h,reduzida);
            return comparar(original,reconhecer(menor,prazo));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw indisponivel();
        } catch (IOException | TimeoutException | ExecutionException e) {
            throw indisponivel();
        } finally {
            VAGAS.release();
        }
    }

    static Resultado comparar(List<Candidato> primeira,List<Candidato> segunda) {
        var comuns=primeira.stream().filter(segunda::contains).toList();
        return new Resultado(comuns,comuns.size()!=primeira.size() || comuns.size()!=segunda.size());
    }

    // O navegador envia somente luminância. O processo recebe uma imagem PGM construída aqui.
    private static List<Candidato> reconhecer(Imagem img,long prazo)
            throws IOException,InterruptedException,TimeoutException,ExecutionException {
        var builder=new ProcessBuilder("tesseract","stdin","stdout","-l","eng","--psm","6","--dpi","200");
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().clear();
        builder.environment().put("OMP_THREAD_LIMIT","1");
        Process processo=builder.start();
        try {
            var tarefa=new FutureTask<>(()->{
                try (var out=processo.getOutputStream()) {
                    out.write(("P5\n"+img.largura()+" "+img.altura()+"\n255\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(img.pixels());
                }
                try (var in=processo.getInputStream()) {
                    var bytes=in.readNBytes(8193);
                    if (bytes.length>8192 || processo.waitFor()!=0) throw new IOException();
                    return new String(bytes,StandardCharsets.UTF_8);
                }
            });
            Thread.startVirtualThread(tarefa);
            return interpretar(tarefa.get(prazo-System.nanoTime(),TimeUnit.NANOSECONDS),img.lado());
        } finally {
            if (processo.isAlive()) processo.destroyForcibly();
        }
    }

    private static Falha indisponivel() {
        return new Falha(SERVICE_UNAVAILABLE,"Leitura indisponível. Digite os valores ou tente novamente.");
    }

    static List<Candidato> interpretar(String texto,String lado) {
        var lista=new ArrayList<Candidato>();
        for (String linha:texto.lines().toList()) {
            if (lista.size()>=12) break;
            String s=Normalizer.normalize(linha.toUpperCase(Locale.ROOT),Normalizer.Form.NFD)
                .replaceAll("\\p{M}","").replace('−','-').replaceAll("[-–] +(?=\\d)","-");
            var hora=HORA.matcher(s);
            if (hora.find()) lista.add(new Candidato("hora","%02d:%s".formatted(Integer.parseInt(hora.group(1)),hora.group(2))));
            s=hora.replaceAll(" ").replaceAll("\\b[0-9]{1,4}[-/.][0-9]{1,2}[-/.][0-9]{1,4}\\b"," ");
            if (s.matches(".*(?:°\\s*F|[0-9]F\\b|\\bF\\b|FAHRENHEIT).*")) continue;
            var valores=VALOR.matcher(s);
            var encontrados=valores.results().toList();
            for (var m:encontrados) {
                if (lista.size()>=12) break;
                BigDecimal n=new BigDecimal(m.group().replace(',','.'));
                String campo="";
                if (s.substring(m.end()).stripLeading().startsWith("%") ||
                    encontrados.size()==1 && s.matches(".*\\b(RH|UR|HUMIDITY|UMIDADE)\\b.*")) {
                    if (n.signum()<0 || n.doubleValue()>100) continue;
                    campo="umidade";
                } else if (encontrados.size()==1) {
                    boolean in=s.matches(".*\\bIN\\b.*"),out=s.matches(".*\\bOUT\\b.*");
                    boolean max=s.matches(".*\\b(MAX|MAXIMA)\\b.*"),min=s.matches(".*\\b(MIN|MINIMA)\\b.*");
                    if (s.matches(".*\\b(ATUAL|CURRENT|NOW)\\b.*")) campo="tempAtual";
                    else if (in!=out && !(max && min))
                        campo=(min || !max && "min".equals(lado)?"tempMin":"tempMax")+(in?"In":"");
                }
                lista.add(new Candidato(campo,n.toPlainString()));
            }
        }
        // Conflitos e campos sem rótulo exigem associação explícita.
        return lista.stream().map(c->!c.campo().isEmpty() && lista.stream().filter(o->o.campo().equals(c.campo())).count()>1
                && !c.campo().equals("hora") ? new Candidato("",c.valor()):c).distinct().toList();
    }
}
