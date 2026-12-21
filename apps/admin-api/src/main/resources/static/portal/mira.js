'use strict'

// O portal e a edição portátil usam a mesma tela de ensaio.
function miraBancada(host, dados, enviar, lote, lerArquivo, abrirReal) {
  host.replaceChildren()
  host.className='mira'
  const el=(parent,tag,text='',cls='')=>{
    const node=document.createElement(tag)
    node.className=cls
    node.textContent=text
    parent.append(node)
    return node
  }
  function button(parent,label,fn,cls=''){
    const b=el(parent,'button',label,cls)
    b.type='button'
    b.onclick=fn
    return b
  }
  function disclosure(parent,title){
    const box=el(parent,'details')
    el(box,'summary',title)
    return box
  }
  function txt(parent,text){
    const pre=el(parent,'pre',text)
    pre.tabIndex=0
  }
  let filtro='Todas', busca='', pos='04', busy=false
  const principal=host
  const menu=el(principal,'div','','mi-tabs mi-modes')
  host=el(principal,'div')
  const inspector=el(principal,'div')
  inspector.hidden=true
  const realHost=abrirReal ? el(principal,'div') : null
  if (realHost) realHost.hidden=true
  let realLoaded=false
  function mode(target){
    host.hidden=target!=='fila'
    inspector.hidden=target!=='txt'
    if (realHost) realHost.hidden=target!=='real'
    fila.setAttribute('aria-pressed',String(target==='fila'))
    arquivo.setAttribute('aria-pressed',String(target==='txt'))
    if (realBtn) realBtn.setAttribute('aria-pressed',String(target==='real'))
    if (target==='real' && !realLoaded) { realLoaded=true; abrirReal(realHost) }
  }
  const fila=button(menu,'Fila de conferência',()=>mode('fila'))
  const arquivo=button(menu,'Inspecionar TXT',()=>mode('txt'))
  const realBtn=abrirReal ? button(menu,'Estações reais (COM5 / TXT)',()=>mode('real')) : null
  mode('fila')
  el(inspector,'p','Somente leitura. Cada bloco preserva a ordem de impressão. Os resultados não entram na fila.')
  const fontes=el(inspector,'div','','mi-tabs')
  const result=el(inspector,'div')
  function preview(nome,info){
    result.replaceChildren()
    el(result,'strong',nome+' · '+info.blocos.length+' blocos · '+info.bytes+' bytes')
    el(result,'small','SHA-256 · '+info.sha256)
    for(const [i,b] of info.blocos.entries()){
      const cab=b.cabecalho_patient
      const box=disclosure(result,[String(i+1).padStart(2,'0'),b.categoria,
        cab?'Pos. '+cab.ordem+' · '+cab.identificador:'',b.carimbo_cobas_literal].filter(Boolean).join(' · '))
      if(i===0) box.open=true
      if(b.motivo) el(box,'p',b.motivo,'mi-error')
      for(const m of b.resultados)
        el(box,'p',[m.codigo,m.comparador,m.valor,m.unidade,m.flag].filter(Boolean).join(' '))
      txt(box,b.texto_original)
    }
  }
  let request=0
  for(const [nome,info] of Object.entries(dados.exemplos)){
    button(fontes,nome.includes('rotina')?'Rotina e repetições':'Exceções e controle',()=>{request++;preview(nome,info)})
    if(!result.childElementCount) preview(nome,info)
  }
  if(lerArquivo){
    const local=el(inspector,'label','Inspecionar cópia fechada e descaracterizada nesta máquina')
    inspector.insertBefore(local,result)
    const input=el(local,'input')
    input.type='file';input.accept='.txt'
    input.onchange=async()=>{
      const file=input.files[0]
      if(!file)return
      const token=++request
      result.textContent='Lendo TXT…'
      try {
        const info=await lerArquivo(file)
        if(token===request)preview(file.name,info)
      }catch(err){if(token===request)result.textContent=err.message}
      input.value=''
    }
    inspector.insertBefore(button(inspector,'Limpar visualização',()=>{request++;result.replaceChildren()}),result)
  }
  const title=el(host,'div','','mi-top')
  const resumo=el(title,'strong')
  const rev=el(title,'small')
  const tabs=el(host,'div','','mi-tabs')
  const search=el(host,'input')
  search.type='search'
  search.placeholder='Buscar por posição, sufixo, pedido ou exame'
  search.setAttribute('aria-label',search.placeholder)
  const layout=el(host,'div','','mi-layout')
  const lista=el(layout,'div','','mi-list')
  const detail=el(layout,'div','','mi-detail')
  const log=el(host,'div','','mi-log')
  const initial=disclosure(host,'Resumo inicial do coletor')
  el(initial,'p',lote.fichas.length+' fichas · '+lote.fichasRetidas+' fichas retidas · '+lote.blocosRetidos+' bloco fora da fila')
  const itens=el(initial,'ul')
  for(const f of lote.fichas)
    el(itens,'li',f.amostra+' · '+f.medicoes.map(m=>[m.exame,m.valor,m.unidade].join(' ')).join(' · '))
  el(initial,'small','Referência inicial para comparação. A conferência de ensaio não altera a seleção do PDF.')
  const legenda={conferir:'Conferida',simular:'Nova leitura recebida',reabrir:'Reaberta'}
  function evento(parent,h){
    el(parent,'strong','Posição '+h.posicao+' · '+legenda[h.acao]+(h.codigo?' · '+h.codigo+' · '+h.valor+' mg/dl':''))
    el(parent,'small',new Date(h.instante).toLocaleString('pt-BR')+' · '+h.autor+' · revisão '+h.revisao)
  }
  function render(){
    const all=dados.fichas
    const feitas=all.filter(f=>f.status==='Conferida').length
    resumo.textContent='Rodada R1 · '+feitas+' de '+all.length+' fichas conferidas'
    rev.textContent='Coletor '+lote.revisaoColetor+' · Revisão '+dados.revisao
    tabs.replaceChildren()
    const filtros={'Todas':()=>true,'Pendentes':f=>f.status!=='Conferida',
      'Ambíguas':f=>f.status==='Ambígua','Repetições':f=>f.status==='Repetição',
      'Incompletas':f=>f.status==='Incompleta','Conferidas':f=>f.status==='Conferida'}
    for(const [key,fn] of Object.entries(filtros)){
      const b=button(tabs,key+' '+all.filter(fn).length,()=>{filtro=key;render();tabs.children[Object.keys(filtros).indexOf(key)].focus()})
      b.setAttribute('aria-pressed',String(key===filtro))
    }
    const rows=all.filter(f=>filtros[filtro](f) &&
      [f.posicao,f.sufixo,f.exame,...f.candidatos.flatMap(c=>Object.values(c))].join(' ').toLowerCase().includes(busca))
    const current=rows.find(f=>f.posicao===pos)||rows[0]
    pos=current?.posicao
    lista.replaceChildren()
    for(const f of rows){
      const b=button(lista,'',()=>{pos=f.posicao;render();detail.focus({preventScroll:true})
        if(matchMedia('(max-width:740px)').matches) detail.scrollIntoView({block:'start'})})
      b.dataset.pos=f.posicao
      b.setAttribute('aria-pressed',String(f===current))
      el(b,'strong','Pos. '+f.posicao+' · '+f.sufixo)
      el(b,'span',f.status,'mi-state')
    }
    detail.replaceChildren()
    detail.tabIndex=-1
    if(current) ficha(current)
    else el(detail,'p','Nenhuma ficha corresponde à seleção.')
    log.replaceChildren()
    const controles=disclosure(log,'Controle separado · PRO IN')
    el(controles,'p','Preservado no TXT e excluído da fila de pacientes.')
    txt(controles,dados.controle)
    const history=disclosure(log,'Histórico da rodada ('+dados.historico.length+')')
    if(!dados.historico.length) el(history,'p','Ainda não há decisões.')
    for(const h of dados.historico) evento(history,h)
    const raw=disclosure(log,'TXT original da rodada')
    txt(raw,dados.bruto)
    button(raw,'Baixar TXT fictício',()=>{
      const a=document.createElement('a')
      a.href=URL.createObjectURL(new Blob([dados.bruto],{type:'text/plain'}))
      a.download='MIRA-R1-ENSAIO.txt'
      a.click()
      setTimeout(()=>URL.revokeObjectURL(a.href),1000)
    })
  }
  function ficha(f){
    const heading=el(detail,'div','','mi-top')
    el(heading,'h3','Posição '+f.posicao+' · '+f.exame)
    el(heading,'span',f.status,'mi-state')
    const motivos={
      'Repetição':'Compare as leituras e escolha uma para esta conferência.',
      'Ambígua':'Dois pedidos terminam em '+f.sufixo+'. Confira o código completo na etiqueta de ensaio.',
      'Incompleta':'Falta o fim da impressão. A ficha permanece retida para conferência na bancada.',
      'A conferir':'Confira a etiqueta mesmo com um único pedido candidato.',
      'Conferida':'Decisão registrada somente no ensaio. Nenhum resultado foi transmitido.'}
    el(detail,'p',motivos[f.status])
    const orig=disclosure(detail,'Ver impressão original ('+f.originais.length+')')
    for(const t of f.originais) txt(orig,t)
    const msg=el(detail,'p','','mi-error')
    msg.setAttribute('role','alert')
    async function change(acao,extra={}){
      if(busy) return
      busy=true
      const rev=dados.revisao
      host.querySelectorAll('button,input,select').forEach(b=>b.disabled=true)
      try {
        dados=await enviar({acao,posicao:f.posicao,revisao:rev,...extra})
        filtro='Todas'
        pos=f.posicao
        render()
        detail.focus({preventScroll:true})
      } catch(err) {msg.textContent=err.message}
      finally{
        host.querySelectorAll('button,input,select').forEach(b=>b.disabled=false)
        busy=false
      }
    }
    if(f.status==='Incompleta') return
    if(f.status==='Conferida'){
      evento(detail,f.eventos[0])
      button(detail,'Reabrir conferência',()=>change('reabrir'))
    }else{
      const etiqueta=disclosure(detail,'Consultar etiqueta fictícia da posição '+f.posicao)
      el(etiqueta,'strong','R1 · Posição '+f.posicao+' · '+f.etiqueta+' · '+f.exame)
      const form=el(detail,'form','','mi-form')
      const group=el(form,'fieldset')
      el(group,'legend','Leitura do equipamento')
      for(const [i,m] of f.leituras.entries()){
        const label=el(group,'label')
        const input=el(label,'input')
        input.type='radio';input.name='medicao';input.value=m.id;input.required=true
        input.checked=f.leituras.length===1
        el(label,'span','Leitura '+(i+1)+' · '+m.valor+' '+m.unidade)
      }
      const label=el(form,'label','Pedido · atendimento · amostra')
      const select=el(label,'select')
      select.required=true
      select.add(new Option('Selecione o pedido',''))
      for(const c of f.candidatos) select.add(new Option([c.codigo,c.atendimento,c.amostra].join(' · '),c.codigo))
      const prova=el(form,'label','Código completo da etiqueta fictícia')
      const code=el(prova,'input')
      code.required=true;code.maxLength=6;code.pattern='[0-9]{6}';code.inputMode='numeric'
      code.autocomplete='off';code.placeholder='Digite os seis dígitos'
      const check=el(form,'label','','mi-check')
      const confirm=el(check,'input')
      confirm.type='checkbox';confirm.required=true
      el(check,'span','Conferi posição, atendimento, amostra e exame.')
      form.oninput=ev=>{if(ev.target!==confirm) confirm.checked=false}
      const save=el(form,'button','Registrar conferência','primary')
      save.type='submit'
      form.onsubmit=ev=>{
        ev.preventDefault()
        if(code.value!==select.value){msg.textContent='O código digitado difere do pedido selecionado.';return}
        const pedido=f.candidatos.find(c=>c.codigo===select.value)
        change('conferir',{...pedido,medicao:Number(form.elements.medicao.value),confirmado:confirm.checked})
      }
    }
    if(f.novaLeitura) button(detail,'Simular nova leitura',()=>change('simular'),'mi-sim')
    if(f.eventos.length){
      const events=disclosure(detail,'Histórico da ficha ('+f.eventos.length+')')
      for(const h of f.eventos) evento(events,h)
    }
  }
  search.oninput=()=>{busca=search.value.toLowerCase().trim();render()}
  render()
}
