'use strict'

const assistencia=(()=>{
  const campos={tempMin:'Mínima OUT (°C)',tempMax:'Máxima OUT (°C)',tempMinIn:'Mínima IN (°C)',
    tempMaxIn:'Máxima IN (°C)',tempAtual:'Atual (°C)',umidade:'Umidade (%)',hora:'Hora'}
  const regras={
    '1-2s':'Uma medição passou de dois desvios padrão em relação ao alvo.',
    '1-3s':'Uma medição passou de três desvios padrão em relação ao alvo.',
    '2-2s':'Duas medições seguidas passaram de dois desvios padrão do mesmo lado do alvo.',
    'R-4s':'O motor registrou uma distância maior que quatro desvios padrão entre duas medições consecutivas.',
    '4-1s':'Quatro medições seguidas passaram de um desvio padrão do mesmo lado do alvo.',
    '10x':'Dez medições consecutivas ficaram do mesmo lado do alvo.',
    'Fora da faixa':'O valor registrado ficou fora do intervalo da referência.',
    'Fora da tolerância':'A diferença para o alvo excedeu a tolerância percentual cadastrada.',
    'Divergência':'O resultado qualitativo difere do esperado na referência.'
  }
  function node(host,tag,text='',cls='') {
    const el=appendText(host,tag,text)
    el.className=cls
    return el
  }
  function button(host,label,run,variant='') {
    const b=node(host,'button',label,'hx-btn '+variant)
    b.type='button'
    b.onclick=run
    return b
  }
  function aviso(host) {
    const el=node(host,'p','','ia-aviso')
    el.setAttribute('role','status')
    return el
  }
  function busy(b,active) {
    b.disabled=active
    b.setAttribute('aria-busy',String(active))
  }
  function confirmar(host,text) {
    const label=node(host,'label','','hx-confirm')
    const check=node(label,'input')
    check.type='checkbox'
    node(label,'span',text)
    return check
  }

  // Só os pixels do visor seguem para o leitor da Hexxon. O anexo original segue o fluxo de salvar.
  async function raster(file) {
    if (!['image/jpeg','image/png','image/webp'].includes(file.type) || file.size>3*1024*1024)
      throw Error('Use JPEG, PNG ou WebP de até 3 MB por imagem.')
    const img=await createImageBitmap(file).catch(()=>{throw Error('Não foi possível abrir a imagem. Escolha outra foto.')})
    try {
      if (Math.min(img.width,img.height)<16) throw Error('A foto é pequena demais. Fotografe o visor mais de perto.')
      const scale=Math.min(2,1500/Math.max(img.width,img.height),Math.sqrt(1750000/(img.width*img.height)))
      const canvas=document.createElement('canvas')
      const largura=canvas.width=Math.floor(img.width*scale)
      const altura=canvas.height=Math.floor(img.height*scale)
      const ctx=canvas.getContext('2d')
      ctx.fillStyle='white'
      ctx.fillRect(0,0,largura,altura)
      ctx.drawImage(img,0,0,largura,altura)
      const rgb=ctx.getImageData(0,0,largura,altura).data
      const gray=new Uint8Array(largura*altura)
      let total=0
      for (let i=0;i<gray.length;i++) {
        const k=i*4
        gray[i]=(77*rgb[k]+150*rgb[k+1]+29*rgb[k+2])>>8
        total+=gray[i]
      }
      if (total/gray.length<100) for (let i=0;i<gray.length;i++) gray[i]=255-gray[i]
      const chunks=[]
      for (let i=0;i<gray.length;i+=8192) chunks.push(String.fromCharCode(...gray.subarray(i,i+8192)))
      return {largura,altura,pixels:btoa(chunks.join(''))}
    } finally {img.close()}
  }

  function visor(photos,fields,state,point,extra,update) {
    const task=state.task
    const path=labsPath()+'temperatura/ler-visor'
    const inputs=['max','min'].map(lado=>({lado,el:fields.querySelector('[name=foto'+(lado==='max'?'Max':'Min')+']')}))
    const host=node(photos,'section','','ia-visor')
    const read=button(host,'Ler visor com IA',run)
    node(host,'small','Use fotos nítidas em °C. A Hexxon processa a leitura sem enviar a outros serviços.')
    const notice=aviso(host)
    const results=node(host,'div')
    const applied=new Map()
    let request=0
    for (const key of Object.keys(campos)) {
      fields.querySelector('[name='+key+']').addEventListener('input',()=>{
        // Uma edição manual prevalece se a foto for substituída depois.
        applied.delete(key)
      })
    }
    const ready=()=>inputs.some(({el})=>el.files.length)
    const field=name=>fields.querySelector('[name='+name+']')
    function reset() {
      request++
      results.replaceChildren()
      notice.textContent=''
      busy(read,false)
      read.disabled=!ready()
      for (const [key,entry] of applied) {
        if (field(key).value===entry.newValue) field(key).value=entry.before
      }
      applied.clear()
      task.leituras={}
      update()
    }
    inputs.forEach(({el})=>el.addEventListener('change',reset))
    point.addEventListener('change',reset)
    reset()
    async function run() {
      const token=++request
      const current=()=>token===request && task===state.task && host.isConnected && byId('tempDialog').open
      const ponto=point.value
      const choices=[]
      const messages=[]
      busy(read,true)
      results.replaceChildren()
      try {
        for (const {lado,el} of inputs) {
          const file=el.files[0]
          if (!file) continue
          const title=lado==='max'?'Máxima / geral':'Mínima'
          notice.textContent='Lendo o visor · '+title
          try {
            const imagem=await raster(file)
            if (!current()) return
            const response=await api(path,{...imagem,unidade:state.unidade,ponto,lado})
            if (!current()) return
            if (!response.sugestoes.length) {
              messages.push(title+' sem leitura. Digite os valores ou escolha outra foto.')
              continue
            }
            if (response.divergencia) messages.push(title+' · As leituras divergiram em parte da foto. Digite os valores omitidos.')
            choices.push({lado,title,...response})
          } catch(err) {
            if (!current()) return
            messages.push(title+' · '+err.message)
          }
        }
        if (!current()) return
        notice.textContent=messages.join(' ')
        if (choices.length) show(choices)
      } finally {if (current()) busy(read,false)}
    }

    function show(groups) {
      node(results,'h3','Conferir sugestões')
      node(results,'p','Marque apenas os valores conferidos. Verifique o sinal, a vírgula e o sensor na foto.')
      const rows=[]
      for (const {title,lado,evento,sugestoes} of groups) {
        node(results,'strong',title,'ia-origem')
        for (const {campo,valor} of sugestoes) {
          const row=node(results,'div','','ia-candidato')
          const check=confirmar(row,valor.replace('.',','))
          const dest=node(row,'select')
          dest.setAttribute('aria-label','Destino de '+valor+' · '+title)
          dest.add(new Option('Escolha o campo',''))
          for (const [key,name] of Object.entries(campos)) {
            if ((key==='hora')===(campo==='hora')) dest.add(new Option(name,key))
          }
          dest.value=campo
          const hint=node(row,'small')
          const refresh=()=>{
            const old=dest.value && field(dest.value).value
            hint.textContent=old!=='' && old!==valor?'Substitui o valor '+old.replace('.',','):''
          }
          refresh()
          check.onchange=()=>{error.textContent=''}
          dest.onchange=()=>{check.checked=false;error.textContent='';refresh()}
          rows.push({check,dest,valor,evento,lado})
        }
      }
      const error=aviso(results)
      const actions=node(results,'div','','hx-group')
      button(actions,'Descartar',()=>{results.replaceChildren();read.focus()},'plain')
      button(actions,'Aplicar conferidos',()=>{
        const chosen=rows.filter(r=>r.check.checked)
        const keys=chosen.map(r=>r.dest.value)
        if (!chosen.length || keys.includes('') || new Set(keys).size!==keys.length) {
          error.textContent='Marque os valores conferidos e use cada campo uma só vez.'
          return
        }
        for (const {dest,valor} of chosen) {
          const el=field(dest.value)
          if (el.type==='number' && (+valor<Number(el.min) || +valor>Number(el.max))) {
            error.textContent='Confira o valor de '+campos[dest.value]+'.'
            return
          }
        }
        for (const {dest,valor,evento,lado} of chosen) {
          const key=dest.value,el=field(key)
          const before=applied.get(key)?.before ?? el.value
          el.value=valor
          applied.set(key,{before,newValue:el.value})
          task.leituras[lado]=evento
          if (extra.contains(el)) extra.open=true
        }
        update()
        results.replaceChildren()
        notice.textContent='Campos preenchidos. Revise a medição antes de salvar.'
        field(keys[0]).focus()
      })
    }
  }

  function serie(root,ref,rows,inicio,fim) {
    const host=node(root,'section','','hx-panel ia-serie')
    const heading=node(host,'div','','hx-row')
    const title=node(heading,'div')
    node(title,'h2','Assistência de CQ')
    node(title,'small','Resumo e tendência da referência no período selecionado.')
    const run=button(heading,'Analisar série',analyze)
    run.setAttribute('aria-expanded','false')
    const notice=aviso(host)
    const body=node(host,'div','','ia-resumo')
    const path=labsPath()+'cq/analisar'
    const unidade=cqState.state.unidade
    async function analyze() {
      if (body.childElementCount) {
        body.hidden=!body.hidden
        run.textContent=body.hidden?'Ver análise':'Ocultar análise'
        run.setAttribute('aria-expanded',String(!body.hidden))
        return
      }
      busy(run,true)
      notice.textContent='Analisando a série…'
      try {
        const versoes=rows.map(({atual})=>({id:atual.id,revisao:atual.revisao}))
        const data=await api(path,{unidade,referencia:ref.id,inicio:inicio||null,fim:fim||null,versoes})
        if (!host.isConnected) return
        notice.textContent=''
        render(body,data,ref)
        if (data.sinalizadas) conversa.investigar(body,rows,{unidade,referencia:ref.id,inicio:inicio||null,fim:fim||null,versoes})
        run.textContent='Ocultar análise'
        run.setAttribute('aria-expanded','true')
      } catch(e) {
        notice.textContent=e.message
      } finally {busy(run,false)}
    }
  }

  function render(body,d,ref) {
    const periodo=localDate(d.primeira)+' a '+localDate(d.ultima)
    const resumo=d.medicoes+(d.medicoes===1?' medição · ':' medições · ')+d.sinalizadas+' com sinal · '+d.pendentes+' com pós-calibração pendente'
    node(body,'strong',resumo)
    node(body,'small',ref.nome+' · '+ref.nivel+' · Lote '+ref.lote+' · '+periodo)
    const trend=d.tendencia
    let frase=''
    if (trend) {
      const slope=Number(trend.inclinacao.toPrecision(4))
      const unit=ref.medida?' '+ref.medida:''
      frase='Variação estimada de '+(slope>0?'+':'')+slope.toLocaleString('pt-BR',{maximumSignificantDigits:4})+unit+
        ' por medição nas últimas '+trend.amostras+' leituras.'
      node(body,'h3','Tendência da série')
      node(body,'p',frase)
      node(body,'small','Regressão linear pela ordem das medições · R² '+trend.r2.toLocaleString('pt-BR',{maximumFractionDigits:3})+
        '. O ajuste descreve o período e não prevê a próxima leitura.')
    } else node(body,'p',ref.modo==='texto'?'Série qualitativa. A análise considera as divergências registradas.':
      'A tendência precisa de pelo menos cinco medições numéricas neste período.')
    node(body,'h3',d.sinais.length?'Como interpretar os sinais':'Nenhum sinal registrado no período')
    for (const s of d.sinais) {
      const line=node(body,'div','','ia-regra')
      node(line,'span',s.regra,'hx-tag').dataset.state='warning'
      const info=node(line,'div')
      node(info,'strong',s.ocorrencias+'× · Último em '+localDate(s.ultima))
      node(info,'p',regras[s.regra] || 'Sinal preservado na série. Consulte o histórico da medição de origem.')
    }
    if (d.sinais.length) node(body,'small','Os sinais da série podem considerar medições anteriores ao período e versões históricas.')
    node(body,'p','Confira o histórico e a referência antes de usar o resumo. A análise não altera decisões nem libera resultados.','ia-limite')
    const draft=node(body,'details','','hx-review')
    node(draft,'summary','Revisar texto para observação')
    const wrap=node(draft,'label','Rascunho editável','hx-field')
    const text=node(wrap,'textarea')
    text.rows=4
    text.value=[ref.nome+' · '+ref.nivel+' · Lote '+ref.lote+' · '+periodo+'.',resumo+'.',
      d.sinais.map(s=>s.regra+' ('+s.ocorrencias+'×)').join(', '),frase].filter(Boolean).join(' ')
    const checked=confirmar(draft,'Revisei o texto e os dados da série.')
    const result=aviso(draft)
    const copy=button(draft,'Copiar observação',async()=>{
      try {await navigator.clipboard.writeText(text.value);result.textContent='Texto copiado.'}
      catch {text.select();result.textContent='Texto selecionado. Use o comando de copiar.'}
    })
    copy.disabled=true
    checked.onchange=()=>{copy.disabled=!checked.checked || !text.value.trim()}
    text.oninput=()=>{checked.checked=false;copy.disabled=true;result.textContent=''}
  }
  return {visor,serie}
})()
