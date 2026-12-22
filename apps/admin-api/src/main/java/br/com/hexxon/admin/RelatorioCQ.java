package br.com.hexxon.admin;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.HashMap;
import static br.com.hexxon.admin.DocumentosCQ.*;
import static br.com.hexxon.admin.Qualidade.*;

final class RelatorioCQ {
    private static final DateTimeFormatter DATA=DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final Map<String,String> AREAS=Map.of("bioquimica","Bioquímica","imunologia","Imunologia",
        "hematologia","Hematologia","coagulacao","Coagulação","uroanalise","Uroanálise",
        "microbiologia","Microbiologia","parasitologia","Parasitologia");

    static Color corMarca(String hex) {
        if (hex==null || !hex.matches("#[0-9a-fA-F]{6}")) return new Color(84,47,131);
        int r=Integer.parseInt(hex.substring(1,3),16);
        int g=Integer.parseInt(hex.substring(3,5),16);
        int b=Integer.parseInt(hex.substring(5,7),16);
        double lum=0.2126*r/255.0 + 0.7152*g/255.0 + 0.0722*b/255.0;
        if (lum>0.42) return new Color((int)(r*0.55),(int)(g*0.55),(int)(b*0.55));
        return new Color(r,g,b);
    }
    private static Color fundoSuave(Color marca) {
        return new Color((marca.getRed()+255*9)/10,(marca.getGreen()+255*9)/10,(marca.getBlue()+255*9)/10);
    }
    private static Font fonte(int tamanho,boolean destaque,Color cor) {
        return FontFactory.getFont(FontFactory.HELVETICA,tamanho,destaque?Font.BOLD:Font.NORMAL,cor);
    }
    private static String valor(Object x) {
        if (x==null || x.toString().isBlank()) return "—";
        if (x instanceof LocalDate d) return DATA.format(d);
        if (x instanceof BigDecimal n) return n.stripTrailingZeros().toPlainString().replace('.',',');
        if (x instanceof Double) return x.toString().replace('.',',');
        return x.toString();
    }
    private static PdfPTable tabela(Color marca,float[] larguras,String... titulos) {
        var t=new PdfPTable(larguras);
        t.setWidthPercentage(100);
        t.setSpacingBefore(9);
        t.setSpacingAfter(8);
        t.setHeaderRows(1);
        t.setSplitLate(false);
        for (String titulo:titulos) {
            var cell=new PdfPCell(new Phrase(titulo,fonte(9,true,Color.WHITE)));
            cell.setBackgroundColor(marca);
            cell.setPadding(6);
            cell.setBorder(Rectangle.NO_BORDER);
            t.addCell(cell);
        }
        return t;
    }
    private static void linha(PdfPTable t,Color suave,Object... campos) {
        boolean alternada=t.size()%2==0;
        for (var campo:campos) {
            var cell=new PdfPCell(new Phrase(valor(campo),fonte(9,false,Color.DARK_GRAY)));
            cell.setPadding(6);
            cell.setBorder(Rectangle.NO_BORDER);
            if (alternada) cell.setBackgroundColor(suave);
            t.addCell(cell);
        }
    }
    private static String parametro(Referencia r) {
        return switch (r.modo()) {
            case "texto" -> "Esperado "+r.esperado();
            case "intervalo" -> valor(r.minimo())+" a "+valor(r.maximo());
            case "percentual" -> valor(r.alvo())+" ± "+valor(r.percentual())+"%";
            default -> "Alvo "+valor(r.alvo())+" · DP "+valor(r.dp());
        };
    }
    private static void titulo(Document doc,Color marca,String texto) {
        doc.add(new Paragraph(texto,fonte(12,true,marca)));
    }

    static byte[] comprovante(String empresa,String cor,GestaoRelatoriosCQ.Ficha ficha) {
        Color marca=corMarca(cor);
        Color suave=fundoSuave(marca);
        var d=ficha.documento();
        var bytes=new ByteArrayOutputStream();
        var doc=new Document(PageSize.A4,36,36,38,44);
        var writer=PdfWriter.getInstance(doc,bytes);
        writer.setPageEvent(new PdfPageEventHelper(){
            @Override public void onEndPage(PdfWriter w,Document page) {
                ColumnText.showTextAligned(w.getDirectContent(),Element.ALIGN_LEFT,
                    new Phrase("ENSAIO · Sem validade oficial   /   "+d.id()+"   /   "+ficha.estado()
                        +"   /   Página "+w.getPageNumber(),fonte(8,true,marca)),page.left(),20,0);
            }
        });
        var formato=DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss XXX").withZone(java.time.ZoneId.systemDefault());
        doc.open();
        try {
            titulo(doc,marca,empresa+"   /   "+d.unidade());
            doc.add(new Paragraph("Histórico documental · "+AREAS.get(d.area()),fonte(19,true,marca)));
            var info=tabela(marca,new float[]{2,2,3},"Situação","Etiqueta","Período do relatório");
            linha(info,suave,ficha.estado(),ficha.etiqueta(),valor(d.inicio())+" a "+valor(d.fim()));
            doc.add(info);
            titulo(doc,marca,"PDF original");
            doc.add(new Paragraph("Emissão "+d.id()+"\n"+d.autor()+" · "+formato.format(d.criadoEm())
                +"\nSHA-256   "+d.resumo(),fonte(10,false,Color.DARK_GRAY)));
            var tabela=tabela(marca,new float[]{2,3,4},"Data e ação","Responsável","Registro");
            for (var e:ficha.eventos()) {
                String acao=switch(e.acao()) {
                    case "assinar" -> "Assinatura";
                    case "cancelar" -> "Cancelamento";
                    default -> "Etiqueta";
                };
                linha(tabela,suave,e.revisao()+" · "+acao+"\n"+formato.format(e.criadoEm()),e.nome()+"\n"+e.autor()
                    +"\n"+e.papel()+"\nVínculo "+e.vinculo(),e.detalhe());
            }
            doc.add(tabela);
            titulo(doc,marca,"Consulta em "+formato.format(java.time.OffsetDateTime.now()));
            doc.add(new Paragraph("O histórico reflete a situação no momento da consulta. Confira a situação atual no portal. "
                +"A assinatura interna registra o aceite da conta autenticada mediante confirmação de senha. "
                +"Este comprovante não contém assinatura digital com certificado.",fonte(10,false,Color.DARK_GRAY)));
        } finally { doc.close(); }
        return bytes.toByteArray();
    }

    static byte[] gerar(Emissao e,String empresa,String cor,String unidade,List<Referencia> refs,List<Resumo> registros,
                        List<Comparativo> pares,List<Sedimento> sedimentos,boolean previa) {
        Color marca=corMarca(cor);
        Color suave=fundoSuave(marca);
        var bytes=new ByteArrayOutputStream();
        var doc=new Document(PageSize.A4.rotate(),32,32,38,42);
        var writer=PdfWriter.getInstance(doc,bytes);
        String area=AREAS.get(e.area());
        String numero=previa?"PRÉVIA · NÃO ARQUIVADA":e.id().toString();
        writer.setPageEvent(new PdfPageEventHelper(){
            @Override public void onEndPage(PdfWriter w,Document d) {
                var cb=w.getDirectContent();
                ColumnText.showTextAligned(cb,Element.ALIGN_LEFT,new Phrase("CQ · "+area+" · "+numero
                    +"   |   ENSAIO · Dados fictícios · Sem validade oficial",fonte(8,true,marca)),d.left(),20,0);
                ColumnText.showTextAligned(cb,Element.ALIGN_RIGHT,new Phrase("Página "+w.getPageNumber(),fonte(8,false,marca)),d.right(),20,0);
            }
        });
        doc.open();
        try {
            titulo(doc,marca,empresa+"   /   "+unidade);
            doc.add(new Paragraph("Controle de qualidade · "+area,fonte(22,true,marca)));
            var info=tabela(marca,new float[]{2,2,2,3},"Período","Emissão","Emitido por","Identificador da emissão");
            linha(info,suave,valor(e.inicio())+" a "+valor(e.fim()),e.criadoEm().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm XXX")),e.autor(),numero);
            doc.add(info);
            if (!registros.isEmpty()) {
                var index=new HashMap<UUID,Referencia>();
                refs.forEach(r->index.put(r.id(),r));
                long n=registros.stream().filter(x->!x.sinais().isEmpty()).count();
                titulo(doc,marca,"Medições "+registros.size()+"   /   Com sinal "+n);
                var t=tabela(marca,new float[]{13,18,16,18,14,16,17},"Data e rodada","Exame e material / nível","Lotes e equipamento",
                    "Referência","Resultado","Sinais e pós-CQ","Autoria e notas");
                for (var x:registros) {
                    var a=x.atual();
                    var r=index.get(x.referencia());
                    var pos=a.posData()!=null?"\nPós "+valor(a.posValor())+" em "+valor(a.posData())
                        +"\nCV "+valor(BigDecimal.valueOf(a.posCv()).setScale(2,java.math.RoundingMode.HALF_UP))
                        +"% · "+x.posStatus():x.pendente()?"\nPós pendente":"";
                    String dupla=a.segundaLeitura()==null?"":"\n"+valor(a.primeiraLeitura())+" / "+valor(a.segundaLeitura())+" · "+a.segundoAutor();
                    linha(t,suave,valor(a.data())+"\n"+a.rodada(),r.nome()+"\n"+r.nivel(),r.lote()+"\n"+r.fabricante()+"\n"+r.equipamento()
                        +(a.loteReagente()==null?"":"\nReagente "+a.loteReagente()),parametro(r)+(a.cvLimite()==null?"":" · CV limite "+valor(a.cvLimite())+"%")+(r.fim()==null?"\nEm aberto":"\nAté "+valor(r.fim())),
                        (a.observado()!=null?a.observado():valor(a.valor())+" "+r.medida())+dupla
                        +(x.variacao()==null?"":"\nVariação "+valor(BigDecimal.valueOf(x.variacao()).setScale(2,java.math.RoundingMode.HALF_UP))+"%"),
                        (x.sinais().isEmpty()?"Sem sinal":String.join(", ",x.sinais()))+pos,a.autor()+" · v"+a.revisao()+"\n"+a.nota());
                }
                doc.add(t);
            }
            if (!pares.isEmpty()) {
                titulo(doc,marca,"Bio × Controle Interno");
                var t=tabela(marca,new float[]{2,2,2,1,1,1,2,2},"Bio e registro","Padrão e registro","Modo","Analito","Bio","Padrão","Intervalo ou %","Autor");
                for (var x:pares) linha(t,suave,valor(x.dataBio())+" "+x.registroBio(),valor(x.dataPad())+" "+x.registroPad(),
                    x.modo(),x.analito(),x.bio(),x.pad(),x.percentual()!=null?valor(x.percentual())+"%":x.minimo()==null?"—":valor(x.minimo())+" a "+valor(x.maximo()),x.autor());
                doc.add(t);
            }
            for (var s:sedimentos) {
                titulo(doc,marca,"Sedimento · "+valor(s.data())+" · "+s.codigo()+" · Limite de CV "+valor(s.limite())+"%");
                var t=tabela(marca,new float[]{2,2,2,1,2},"Parâmetro","A · "+s.primeiro(),"B · "+s.segundo(),"CV (%)","Comparação");
                for (var i:s.itens()) linha(t,suave,i.nome(),i.a(),i.b(),i.cv(),i.divergente()?"Divergência":"Sem divergência");
                doc.add(t);
                doc.add(new Paragraph("Registro de "+s.autor()+" · Analistas declarados   |   Ação corretiva · "+valor(s.acao())+
                    "   |   Observações · "+valor(s.nota()),fonte(9,false,Color.DARK_GRAY)));
            }
            doc.add(new Paragraph("Documento de ensaio sem assinatura ou liberação técnica.",fonte(10,true,marca)));
        } finally { doc.close(); }
        return bytes.toByteArray();
    }
}
