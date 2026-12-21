'use strict'

const conversa=(()=>{
  const dialog=document.getElementById('chatLabs')
  let ativa=null, cancelarVoz=null, cancelarStream=null
  const norm=s=>s.toLowerCase().normalize('NFD').replace(/\p{M}/gu,'').trim().replace(/[.!?]+$/,'').trim()
  function el(host,tag,text='',cls='') {
    const n=appendText(host,tag,text)
    if (cls) n.className=cls
    return n
  }
  function botao(host,text,click,cls='') {
    const b=el(host,'button',text,'hx-btn '+cls)
    b.type='button'
    b.onclick=click
    return b
  }
  function aviso(host) {
    const p=el(host,'p','','chat-aviso')
    p.setAttribute('role','status')
    return p
  }
  function reset() {
    ativa=null
    cancelarVoz?.()
    cancelarStream?.()
    cancelarStream=null
    if (dialog.open) dialog.close()
    dialog.replaceChildren()
  }
  dialog.onclose=()=>{if (!dialog.open) reset()}
  window.addEventListener('pagehide',reset)
  document.addEventListener('visibilitychange',()=>{if(document.hidden) cancelarVoz?.()})

  // A gravação só começa após o clique e a permissão do navegador.
  function microfone(host,unidade,receber,status,ocupado) {
    const b=botao(host,'Falar',iniciar)
    let parar=null
    async function iniciar() {
      if (parar) {parar();return}
      cancelarVoz?.()
      let stream,ctx,no,contador,quantidade=0,finalizado=false
      const amostras=[]
      const atual=()=>cancelarVoz===cancelar && host.isConnected && host.closest('dialog')?.open
      const soltar=()=>{
        stream?.getTracks().forEach(t=>t.stop())
        clearInterval(contador)
        no?.disconnect()
        if (ctx && ctx.state!=='closed') ctx.close().catch(()=>{})
        parar=null
      }
      function cancelar() {
        finalizado=true
        soltar()
        if (cancelarVoz===cancelar) cancelarVoz=null
        b.disabled=false
        b.textContent='Falar'
        b.setAttribute('aria-pressed','false')
        ocupado(false)
        status.textContent=''
      }
      cancelarVoz=cancelar
      b.disabled=true
      ocupado(true)
      status.textContent='Aguardando acesso ao microfone…'
      try {
        ctx=new AudioContext({sampleRate:16000})
        await ctx.resume()
        if (!atual()) {soltar();return}
        await ctx.audioWorklet.addModule('/portal/captura.js')
        if (!atual()) {soltar();return}
        stream=await navigator.mediaDevices.getUserMedia({audio:{channelCount:1},video:false})
        if (!atual()) {soltar();return}
        no=new AudioWorkletNode(ctx,'captura-hexxon')
        no.port.onmessage=({data})=>{
          if (finalizado) return
          amostras.push(data)
          quantidade+=data.length
          if (quantidade>=ctx.sampleRate*15) parar?.()
        }
        ctx.createMediaStreamSource(stream).connect(no)
        no.connect(ctx.destination)
        const inicio=Date.now()
        status.textContent='Gravando · até 15 segundos'
        b.textContent='Parar'
        b.disabled=false
        b.setAttribute('aria-pressed','true')
        parar=async()=>{
          finalizado=true
          soltar()
          b.disabled=true
          status.textContent='Transcrevendo…'
          const bruto=new Float32Array(quantidade)
          let pos=0
          for(const bloco of amostras){bruto.set(bloco,pos);pos+=bloco.length}
          const tamanho=Math.min(240000,Math.floor(quantidade*16000/ctx.sampleRate))
          const bytes=new Uint8Array(tamanho*2)
          const view=new DataView(bytes.buffer)
          for(let i=0;i<tamanho;i++) view.setInt16(i*2,Math.round(32767*Math.max(-1,Math.min(1,bruto[Math.floor(i*ctx.sampleRate/16000)]))),true)
          const partes=[]
          for(let i=0;i<bytes.length;i+=8192) partes.push(String.fromCharCode(...bytes.subarray(i,i+8192)))
          try {
            if(tamanho<5600) throw Error('Gravação muito curta. Fale por pelo menos um segundo.')
            const r=await api(labsPath()+'assistente/voz',{unidade:unidade(),pcm:btoa(partes.join(''))})
            if (!atual()) return
            cancelar()
            if (r.texto) receber(r.texto)
            else status.textContent='Não identifiquei a fala. Tente de novo ou digite.'
          } catch(e){if(atual()){cancelar();status.textContent=e.message}}
        }
        contador=setInterval(()=>{
          const s=Math.floor((Date.now()-inicio)/1000)
          status.textContent='Gravando · '+s+' de 15 segundos'
          if(s>=15) parar?.()
        },250)
      } catch {
        if(atual()) {
          cancelar()
          status.textContent='Microfone indisponível. Confira a permissão do navegador ou digite.'
        } else soltar()
      }
    }
    return b
  }

  function destino(texto) {
    const comando=norm(texto).match(/^(?:abrir|abra|ir para|mostrar|ver) (?:o |a |os |as )?(.+)$/)
    if(!comando) return
    const nome=({'cq':'controle de qualidade','qualidade':'controle de qualidade','estoque':'reagentes',equipamentos:'manutencao',cobas:'interfaceamento','cobas mira':'interfaceamento'})[comando[1]] || comando[1]
    return [...labButtons].find(b=>!b.hidden && norm(b.textContent)===nome)
  }

  async function abrir(caso=null) {
    reset()
    const sessao=ativa={}
    const vigente=()=>ativa===sessao && dialog.open
    const path=labsPath()+'assistente/'
    const cab=el(dialog,'div','','hx-row')
    el(cab,'h2','Hexxon Intelligence').id='chatTitle'
    botao(cab,'Fechar',reset)
    const topo=el(dialog,'div','','chat-topo')
    const corpo=el(dialog,'div','','chat-corpo')
    const entrada=el(dialog,'form','','chat-entrada')
    const status=aviso(entrada)
    status.textContent='Consultando unidades…'
    dialog.showModal()
    let unidades
    try {unidades=await api(path+'unidades')}
    catch(e){if(vigente()) status.textContent=e.message;return}
    if(!vigente()) return
    status.textContent=''
    if (!unidades.length){status.textContent='Sem unidade disponível.';return}
    const unidade=el(topo,'select')
    unidade.setAttribute('aria-label','Unidade da conversa')
    for(const u of unidades) unidade.add(new Option(u.nome,u.id))
    const preferida=caso?.serie.unidade || (labRoute()==='temperatura'?byId('tempUnit'):byId('nativeUnit'))?.value
    if(unidades.some(u=>u.id===preferida)) unidade.value=preferida
    unidade.disabled=!!caso || unidades.length===1
    const limpar=botao(topo,'Limpar',limparChat,'plain')
    const inicio=el(corpo,'div','','chat-inicio')
    el(inicio,'span',caso?'Medição selecionada':'Hexxon Labs','hx-tag')
    el(inicio,'h3',caso?'O que investigar nesta medição?':'Como posso ajudar?')
    el(inicio,'p',caso?'Consulte os registros desta ocorrência. As hipóteses precisam de validação.':
      'Consulte os indicadores, peça uma prévia em PDF ou prepare uma alteração para confirmar.')
    const log=el(corpo,'div','','chat-log')
    log.setAttribute('role','log')
    el(entrada,'small','Revise as respostas. Não informe dados de pacientes. A conversa é apagada ao fechar.')
    const campo=el(entrada,'textarea')
    campo.setAttribute('aria-label','Mensagem')
    campo.maxLength=400
    campo.placeholder='Digite uma pergunta ou um comando'
    campo.rows=2
    const acoes=el(entrada,'div','','hx-row')
    const enviar=el(acoes,'button','Enviar','hx-btn primary')
    enviar.type='submit'
    const parar=botao(acoes,'Interromper',()=>cancelarStream?.(),'plain')
    parar.hidden=true
    const mic=microfone(acoes,()=>unidade.value,transcrito,status,bloquear)
    acoes.prepend(mic)
    let historico=[],ocupada=false
    function limparChat() {
      cancelarVoz?.()
      cancelarStream?.()
      historico=[]
      campo.value=''
      inicio.hidden=false
      log.replaceChildren()
      editar()
      campo.focus()
    }
    unidade.onchange=limparChat
    function bloquear(valor) {
      ocupada=valor
      enviar.disabled=campo.disabled=valor
      unidade.disabled=!!caso || unidades.length===1 || valor
      for(const b of inicio.querySelectorAll('button')) b.disabled=valor
    }
    function editar() {
      const alvo=destino(campo.value)
      enviar.textContent=alvo?'Abrir tela':'Enviar'
      status.textContent=alvo?'Confirme para abrir '+alvo.textContent+'.':''
    }
    function transcrito(texto) {
      campo.value=(campo.value+' '+texto).trim().slice(0,400)
      editar()
      if(!status.textContent) status.textContent='Confira a transcrição antes de enviar.'
      campo.focus()
    }
    campo.oninput=editar
    campo.onkeydown=e=>{
      if(e.key==='Enter' && !e.shiftKey && !e.isComposing){e.preventDefault();entrada.requestSubmit()}
    }
    for(const q of caso?['Que evidências temos?','Que perguntas devo fazer à equipe?']:
      ['Resuma os indicadores da unidade.','Como usar os comandos de voz?','Prepare um relatório PDF.','Quero reagendar uma manutenção.','Quero registrar entrada de frascos.']) {
      botao(inicio,q,()=>{campo.value=q;editar();campo.focus()})
    }
    entrada.onsubmit=async e=>{
      e.preventDefault()
      const pergunta=campo.value.trim()
      if(ocupada || !pergunta) return
      const alvo=destino(pergunta)
      if(alvo){reset();goLab(alvo.dataset.view);return}
      if(/^(abrir|abra|ir para|mostrar|ver) /.test(norm(pergunta))) {
        status.textContent='Destino não encontrado. Diga “Abrir” e o nome de uma tela disponível.'
        return
      }
      inicio.hidden=true
      el(log,'p',pergunta,'chat-pergunta')
      campo.value=''
      bloquear(true)
      limpar.disabled=mic.disabled=true
      parar.hidden=false
      status.textContent='Preparando resposta…'
      corpo.scrollTop=corpo.scrollHeight
      const ac=new AbortController()
      cancelarStream=()=>ac.abort()
      let bloco=null,titulo=null,textoEl=null,fontesMeta=[]
      try {
        const r=await apiStream(path+'chat/stream',{pergunta,unidade:unidade.value,historico,caso},{
          onMeta(meta) {
            if(!vigente()) return
            fontesMeta=meta.fontes||[]
            status.textContent='Recebendo resposta…'
            bloco=el(log,'article','','chat-resposta')
            titulo=el(bloco,'strong','Assistente · respondendo…')
            textoEl=el(bloco,'p','')
            bloco.scrollIntoView({block:'nearest'})
          },
          onDelta(chunk) {
            if(!vigente() || !textoEl) return
            textoEl.textContent+=chunk
            corpo.scrollTop=corpo.scrollHeight
          }
        },ac.signal)
        if(!vigente() || !r) return
        status.textContent=''
        if(!bloco) {
          bloco=el(log,'article','','chat-resposta')
          titulo=el(bloco,'strong','')
          textoEl=el(bloco,'p','')
        }
        titulo.textContent=r.gerada?(caso?'Evidência selecionada por IA':'Assistente · IA'):'Guia do Labs · sem geração'
        textoEl.textContent=r.texto
        const fonte=el(bloco,'details','','hx-review')
        el(fonte,'summary','Conferir dados usados')
        for(const linha of (r.fontes||fontesMeta)) el(fonte,'p',linha)
        if(!caso) intelligenceActions(bloco,pergunta,unidade.value).catch(e=>{if(vigente())el(bloco,"p",e.message)})
        historico=[...historico,{pergunta,resposta:r.texto.slice(0,600)}].slice(-2)
        bloco.scrollIntoView({block:'nearest'})
      } catch(err) {
        if(!vigente()) return
        if(err.name==='AbortError') {
          status.textContent='Resposta interrompida.'
          if(titulo) titulo.textContent='Resposta interrompida'
          if(bloco && !textoEl?.textContent) bloco.remove()
        } else {
          status.textContent=err.message
          if(!bloco || !textoEl?.textContent) {
            bloco?.remove()
            campo.value=pergunta
            log.lastChild?.remove()
            inicio.hidden=!!log.childElementCount
          }
        }
      } finally {
        if(cancelarStream && ac.signal) cancelarStream=null
        if(vigente()) {
          parar.hidden=true
          bloquear(false)
          limpar.disabled=mic.disabled=false
          campo.focus({preventScroll:true})
        }
      }
    }
    campo.focus()
  }

  function investigar(body,rows,serie) {
    const box=el(body,'section','','chat-causa')
    el(box,'h3','Investigação de causas')
    const form=el(box,'div','','hx-group')
    const sel=el(form,'select')
    sel.setAttribute('aria-label','Medição sinalizada')
    for(const x of rows.filter(r=>r.sinais.length).reverse()) {
      sel.add(new Option(localDate(x.atual.data)+' · '+x.atual.rodada+' · '+x.sinais.join(', '),x.atual.id))
    }
    const out=el(box,'div')
    let abortCausa=null
    sel.onchange=()=>{abortCausa?.abort();out.replaceChildren()}
    const pararCausa=botao(form,'Interromper',()=>abortCausa?.abort(),'plain')
    pararCausa.hidden=true
    const run=botao(form,'Investigar causas',async()=>{
      abortCausa?.abort()
      const ac=new AbortController()
      abortCausa=ac
      sel.disabled=run.disabled=true
      pararCausa.hidden=false
      const pedido={serie,medicao:sel.value}
      out.textContent='Consultando registros…'
      let sinteseEl=null
      try {
        const done=await apiStream(labsPath()+'assistente/causas/stream',pedido,{
          onMeta(meta) {
            if(!box.isConnected) return
            const r=meta.caso
            out.replaceChildren()
            el(out,'p','Revisão '+r.revisao+' · '+r.sinais.join(', '),'hx-tag').dataset.state='warning'
            el(out,'p','Uma coincidência de data ou de nome não confirma a causa. Confira cada vínculo com a equipe.')
            const resumoBox=el(out,'div','','ia-resumo-texto')
            el(resumoBox,'strong','Síntese das evidências registradas')
            sinteseEl=el(resumoBox,'p','')
            for(const item of r.evidencias) {
              const row=el(out,'article')
              el(row,'strong',item.origem)
              el(row,'p',item.registro)
              el(row,'p',item.pergunta,'chat-hipotese')
            }
            botao(out,'Conversar sobre a medição',()=>abrir(pedido))
          },
          onDelta(chunk) {
            if(box.isConnected && sinteseEl) sinteseEl.textContent+=chunk
          }
        },ac.signal)
        if(box.isConnected && done && sinteseEl) sinteseEl.textContent=done.texto
      } catch(e){
        if(box.isConnected && e.name!=='AbortError') out.textContent=e.message
      } finally{
        if(abortCausa===ac) abortCausa=null
        if(box.isConnected){pararCausa.hidden=true;sel.disabled=run.disabled=false}
      }
    })
    form.insertBefore(run,pararCausa)
  }
  function ditado(fields,unidade,ponto) {
    const box=el(fields,'details','','hx-review chat-ditado')
    el(box,'summary','Ditar medição')
    el(box,'small','Diga “mínima 2,5, máxima 7, umidade 60”. Confira a transcrição em °C antes de aplicar.')
    const entrada=el(box,'textarea')
    entrada.rows=2
    entrada.maxLength=400
    entrada.setAttribute('aria-label','Transcrição da medição')
    const status=aviso(box)
    const acoes=el(box,'div','','hx-group')
    const aplicar=botao(acoes,'Aplicar valores',()=>{
      if (aplicar.disabled || !previa.length) return
      for(const [campo,valor] of previa) {
        campo.value=String(valor)
        campo.dispatchEvent(new Event('input',{bubbles:true}))
        const extra=campo.closest('details')
        if(extra) extra.open=true
      }
      entrada.value=''
      atualizar()
      status.textContent='Confira a ficha antes de salvar.'
    })
    let previa=[]
    function atualizar() {
      const texto=norm(entrada.value).replace(/\bhumidade\b/g,'umidade').replace(/(menos)\s+/g,'-').replace(/\s+virgula\s+/g,',')
      const nomes={minima:'tempMin',maxima:'tempMax',umidade:'umidade',atual:'tempAtual'}
      previa=[]
      const visiveis=[]
      const resto=texto.replace(/\b(minima|maxima|umidade|atual)\s*[:=]?\s*([-+]?\d{1,3}(?:[.,]\d{1,2})?)(?!\d)/g,(_,nome,v)=>{
        const campo=fields.querySelector('[name='+nomes[nome]+']')
        const valor=Number(v.replace(',','.'))
        if(previa.some(([el])=>el===campo) || valor<Number(campo.min) || valor>Number(campo.max)) return 'invalido'
        previa.push([campo,valor])
        visiveis.push(campo.parentElement.firstChild.textContent+' · '+(campo.value?campo.value+' → ':'')+v)
        return ''
      }).replace(/(?:graus|celsius|por cento|°c|%|\be\b|[.,;\s])/g,'')
      aplicar.disabled=!!resto || !previa.length
      status.textContent=texto?(aplicar.disabled?'Confira os campos e use números como no exemplo.':visiveis.join('  /  ')):''
    }
    const atualizarAnterior=e=>{
      if (!entrada.disabled && ['tempMin','tempMax','tempAtual','umidade'].includes(e.target.name)) atualizar()
    }
    fields.addEventListener('input',atualizarAnterior)
    entrada.oninput=atualizar
    entrada.onkeydown=e=>{if(e.key==='Enter') e.preventDefault()}
    atualizar()
    const mic=microfone(acoes,()=>unidade,texto=>{entrada.value=texto;atualizar();entrada.focus()},status,
      ocupado=>{entrada.disabled=ocupado;if(ocupado) aplicar.disabled=true;else atualizar()})
    acoes.prepend(mic)
    const parar=()=>{if(!dialog.open) cancelarVoz?.();entrada.value='';atualizar()}
    ponto.addEventListener('change',parar)
    box.ontoggle=()=>{if(!box.open && box.isConnected) cancelarVoz?.()}
    byId('tempDialog').addEventListener('close',()=>{
      fields.removeEventListener('input',atualizarAnterior)
      parar()
    },{once:true})
  }
  document.getElementById('openAssistant').onclick=()=>abrir()
  return {reset,investigar,ditado}
})()
