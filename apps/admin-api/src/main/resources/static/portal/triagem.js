'use strict'

const triagem=(()=>{
  function seletor(host,label,itens) {
    const field=cqAdd(host,'label',label,'hx-field')
    const select=cqAdd(field,'select','')
    cqSelect(select,itens)
    return select
  }
  function tag(host,text,state) {
    cqAdd(host,'span',text,'hx-tag').dataset.state=state
  }
  function item(host,nivel,titulo) {
    const line=cqAdd(host,'div','','ia-item')
    const head=cqAdd(line,'div','','hx-group')
    tag(head,nivel,nivel==='Alta'?'error':'warning')
    cqAdd(head,'strong',titulo)
    return line
  }
  function previa(host,r) {
    host.replaceChildren()
    cqAdd(host,'strong',r.prontidao+'% das linhas sem apontamentos')
    cqAdd(host,'small',r.total+' no lote · '+r.erros+' com erro · '+r.revisar+' para revisar')
    if (r.sobreposicao) cqAdd(host,'p','Vigências sobrepostas. Confira a referência e o lote.')
    if (r.avisos.length) {
      const list=cqAdd(host,'div','','ia-achados')
      for (const a of r.avisos) {
        const row=cqAdd(list,'div','','ia-achado')
        tag(row,'Linha '+a.linha,a.erro?'error':'warning')
        cqAdd(row,'span',(a.erro?'Corrigir · ':'Revisar · ')+a.motivo)
      }
    }
    cqAdd(host,'small',r.erros?'Corrija o CSV e selecione o arquivo novamente.':
      'Confira os dados antes de confirmar. A prévia não aplica as regras de Westgard.')
  }

  function prioridades(host,modulos) {
    host.classList.add('ia-fila')
    const descricao=[]
    if (modulos.includes('controle_qualidade')) descricao.push('Sinais de CQ dos últimos 7 dias')
    if (modulos.includes('estoque_reagentes')) descricao.push('Lotes com saldo')
    if (modulos.includes('manutencao_temperaturas')) descricao.push('Manutenções')
    cqAdd(host,'p',descricao.join(' · ')+(descricao.length===1 && modulos.includes('controle_qualidade')?'':'. Prazos vencidos e próximos 30 dias.'))
    const metodo=cqAdd(host,'details','','ia-metodo')
    cqAdd(metodo,'summary','Como a fila é ordenada')
    const criterios=[]
    if (modulos.includes('controle_qualidade')) criterios.push('rejeições de CQ')
    if (modulos.includes('estoque_reagentes')) criterios.push('lotes vencidos ou com até 7 dias de validade')
    if (modulos.includes('manutencao_temperaturas')) criterios.push('manutenções em atraso')
    cqAdd(metodo,'p','Recebem prioridade alta os seguintes casos · '+criterios.join(' · ')+'. Os demais itens têm prioridade média. Dentro de cada grupo, a data mais antiga aparece primeiro.')
    const fields=cqAdd(host,'div','','hx-group ia-filtros')
    const consultar=cqButton(fields,'Ver prioridades',carregar)
    const status=cqAdd(host,'p','','ia-aviso')
    status.setAttribute('role','status')
    const list=cqAdd(host,'div','','ia-lista')
    let unidade,area,request=0
    async function carregar() {
      const n=++request
      const ativo=()=>host.isConnected && n===request
      consultar.disabled=true
      list.replaceChildren()
      status.textContent='Consultando prioridades…'
      try {
        if (!unidade) {
          const unidades=await api(labsPath()+'assistente/unidades')
          if (!ativo()) return
          if (!unidades.length) {status.textContent='Nenhuma unidade disponível.';return}
          unidade=seletor(fields,'Unidade',Object.fromEntries(unidades.map(u=>[u.id,u.nome])))
          unidade.onchange=carregar
          if (modulos.includes('controle_qualidade')) {
            area=seletor(fields,'Área de CQ',{'':'Todas as áreas',...cqAreas})
            area.onchange=carregar
          }
          fields.append(consultar)
          consultar.textContent='Atualizar prioridades'
        }
        const dados=await api(labsPath()+'assistente/prioridades',{unidade:unidade.value,area:area?.value||null})
        if (!ativo()) return
        const itens=dados.itens
        if (!itens.length) {status.textContent='Nenhuma prioridade encontrada neste recorte.';return}
        const altas=itens.filter(x=>x.prioridade==='Alta').length
        status.textContent='Alta prioridade · '+altas+'  /  Média · '+(itens.length-altas)
        let proximo=0
        function pagina() {
          const fim=Math.min(itens.length,proximo+5)
          for (;proximo<fim;proximo++) {
            const x=itens[proximo]
            const line=item(list,x.prioridade,x.nome+' · '+x.codigo)
            cqAdd(line,'small',(x.area?cqAreas[x.area]:labsViews[x.rotina])+' · '+x.motivo+' · '+localDate(x.data))
            labAction(line,x.area?'Ver medições →':'Abrir '+labsViews[x.rotina].toLowerCase()+' →',x.rotina,{
              destino:{unidade:unidade.value,referencia:x.referencia,codigo:x.area?null:x.codigo,area:x.area,data:x.data}})
          }
          if (proximo<itens.length) {
            const mais=cqButton(list,'Ver mais ('+(itens.length-proximo)+')',()=>{mais.remove();pagina()})
          }
        }
        pagina()
      } catch (e) {if (ativo()) status.textContent=e.message}
      finally {if (ativo()) consultar.disabled=false}
    }
  }

  function deriva(host,current,area) {
    host.replaceChildren()
    const box=cqAdd(host,'section','','hx-panel ia-deriva')
    cqAdd(box,'h2','Análise de deriva')
    cqAdd(box,'p','Compare as últimas 60 medições de cada referência ativa com média e desvio padrão. Os sinais preventivos não alteram decisões de CQ.')
    const controls=cqAdd(box,'div','','hx-group ia-filtros')
    const dias=seletor(controls,'Período',{7:'Últimos 7 dias',14:'Últimos 14 dias',30:'Últimos 30 dias',60:'Últimos 60 dias',90:'Últimos 90 dias'})
    dias.value=current.dias||'14'
    const botao=cqButton(controls,'Analisar área',analisar)
    botao.className='hx-btn primary'
    const regras=cqAdd(box,'details','','ia-metodo')
    cqAdd(regras,'summary','Como os sinais são identificados')
    cqAdd(regras,'p','São necessárias 6 medições sem rejeição. A deriva requer variação estimada de pelo menos 2 DP e R² ≥ 0,50. De 6 a 9 medições seguidas do mesmo lado da média formam uma sequência. A partir de 8, há indicação de deslocamento. A deriva tem precedência.')
    cqAdd(regras,'p','Prioridade alta com 8 ou mais pontos do mesmo lado, variação estimada de pelo menos 3 DP ou último |Z| ≥ 2,5. As demais indicações têm prioridade média.')
    const status=cqAdd(box,'p','','ia-aviso')
    const result=cqAdd(box,'div','','ia-lista')
    dias.onchange=()=>{current.dias=dias.value;result.replaceChildren();status.textContent='Selecione Analisar área para atualizar.'}
    const fmt=n=>n.toLocaleString('pt-BR',{maximumFractionDigits:3})
    async function analisar() {
      dias.disabled=botao.disabled=true
      result.replaceChildren()
      status.textContent='Analisando séries…'
      try {
        const r=await api(labsPath()+'assistente/deriva',{unidade:current.state.unidade,area,dias:Number(dias.value)})
        if (!box.isConnected) return
        status.textContent=localDate(r.inicio)+' a '+localDate(r.fim)
        const contagens=cqAdd(result,'div','','ia-contagens')
        for (const [qtd,label] of [[r.avaliadas,'Séries avaliadas'],[r.insuficientes,'Menos de 6 pontos'],[r.rejeitadas,'Com rejeição']]) {
          const info=cqAdd(contagens,'div','')
          cqAdd(info,'strong',qtd)
          cqAdd(info,'small',label)
        }
        cqAdd(result,'strong',r.total?'Sinais para revisar · '+r.alertas.length+' de '+r.total:
          r.avaliadas?'Nenhum sinal preventivo neste período.':'Nenhuma série elegível neste período.')
        for (const x of r.alertas) {
          const p=x.padrao,a=p.ajuste
          const line=item(result,p.prioridade,p.nome)
          cqAdd(line,'strong',[x.nome,x.nivel,x.lote,x.equipamento].filter(Boolean).join(' · '))
          cqAdd(line,'small',a.amostras+' medições · Última em '+localDate(x.ultima)+' · Z '+fmt(p.ultimoZ))
          cqAdd(line,'p','Variação estimada de '+fmt(a.inclinacao*(a.amostras-1))+' DP · '+fmt(a.inclinacao)+' DP por medição · R² '+fmt(a.r2))
          if (p.sequencia) cqAdd(line,'small',p.sequencia+(p.sequencia===1?' ponto final':' pontos consecutivos')+(p.ultimoZ>0?' acima':' abaixo')+' da média.')
          cqButton(line,'Ver gráfico',()=>{
            current.selected=x.referencia
            cq('From').value=r.inicio
            cq('To').value=r.fim
            cqSwitch('grafico')
          })
        }
      } catch (e) {if (box.isConnected) status.textContent=e.message}
      finally {dias.disabled=botao.disabled=false}
    }
  }

  function resumoPainel(host,modulos) {
    host.classList.add('ia-painel')
    cqAdd(host,'p','Consolide indicadores de CQ, estoque, manutenção e temperatura no período selecionado para revisão técnica.')
    const fields=cqAdd(host,'div','','hx-group ia-filtros')
    const dias=seletor(fields,'Período',{7:'Últimos 7 dias',14:'Últimos 14 dias',30:'Últimos 30 dias'})
    dias.value='7'
    const gerar=cqButton(fields,'Gerar resumo',executar)
    gerar.className='hx-btn primary'
    const parar=cqButton(fields,'Interromper',()=>abort?.abort())
    parar.className='hx-btn plain'
    parar.hidden=true
    const status=cqAdd(host,'p','','ia-aviso')
    status.setAttribute('role','status')
    const out=cqAdd(host,'div','','ia-lista')
    let unidade,area,abort=null,request=0
    async function executar() {
      abort?.abort()
      const n=++request
      const ativo=()=>host.isConnected && n===request
      const ac=new AbortController()
      abort=ac
      gerar.disabled=dias.disabled=true
      if (unidade) unidade.disabled=true
      if (area) area.disabled=true
      parar.hidden=false
      out.replaceChildren()
      status.textContent='Preparando resumo operacional…'
      let titulo=null,textoEl=null,fontesMeta=[]
      try {
        if (!unidade) {
          const unidades=await api(labsPath()+'assistente/unidades')
          if (!ativo()) return
          if (!unidades.length) {status.textContent='Nenhuma unidade disponível.';return}
          unidade=seletor(fields,'Unidade',Object.fromEntries(unidades.map(u=>[u.id,u.nome])))
          unidade.disabled=true
          if (modulos.includes('controle_qualidade')) {
            area=seletor(fields,'Área de CQ',{'':'Todas as áreas',...cqAreas})
            area.disabled=true
          }
          fields.append(gerar,parar)
        }
        const done=await apiStream(labsPath()+'assistente/resumo-painel/stream',{
          unidade:unidade.value,area:area?.value||null,dias:Number(dias.value)
        },{
          onMeta(meta) {
            if (!ativo()) return
            fontesMeta=meta.fontes||[]
            status.textContent=localDate(meta.inicio)+' a '+localDate(meta.fim)+' · '+meta.escopo
            if (meta.indicadores?.length) {
              const contagens=cqAdd(out,'div','','ia-contagens')
              for (const m of meta.indicadores) {
                const box=cqAdd(contagens,'div','')
                cqAdd(box,'strong',m.valor)
                cqAdd(box,'small',m.rotulo)
              }
            }
            const bloco=cqAdd(out,'div','','ia-resumo-texto')
            titulo=cqAdd(bloco,'strong','Resumo operacional · gerando…')
            textoEl=cqAdd(bloco,'p','')
          },
          onDelta(chunk) {
            if (ativo() && textoEl) textoEl.textContent+=chunk
          }
        },ac.signal)
        if (!ativo() || !done) return
        if (titulo) titulo.textContent=done.gerada?'Resumo operacional · IA':'Resumo estruturado · sem geração'
        if (textoEl) textoEl.textContent=done.texto
        const det=cqAdd(out,'details','','hx-review')
        cqAdd(det,'summary','Conferir dados usados')
        for (const linha of (done.fontes||fontesMeta)) cqAdd(det,'p',linha)
      } catch (e) {
        if (!ativo()) return
        if (e.name==='AbortError') {
          status.textContent='Resumo interrompido.'
          if (titulo) titulo.textContent='Resumo interrompido'
        } else status.textContent=e.message
      } finally {
        if (abort===ac) abort=null
        if (ativo()) {
          parar.hidden=true
          gerar.disabled=dias.disabled=false
          if (unidade) unidade.disabled=false
          if (area) area.disabled=false
        }
      }
    }
  }
  return {previa,prioridades,deriva,resumoPainel}
})()
