'use strict'

// A sessão da rotina guarda apenas o recorte recebido para o vínculo e a unidade atuais.
const estoque=(()=>{
  const categorias=['Bioquímica','Hematologia','Imunologia','Parasitologia','Microbiologia','Uroanálise',
    'Kit Diagnóstico','Controle CQ','Calibrador','Geral']
  const temperaturas=['2-8°C','15-25°C (Ambiente)','-20°C','-80°C']
  const titulos={conciliar:'Conciliação do estoque',importar:'Importação do LabBio',criar:'Novo lote',editar:'Editar lote',entrada:'Entrada',saida:'Saída',
    abrir:'Abrir unidade',fechar:'Voltar ao estoque',consumo:'Final de uso',ajuste:'Ajustar saldos',
    estornar:'Estornar movimento',encerrar:'Arquivar',reabrir:'Reativar',historico:'Histórico',detalhes:'Detalhes do lote'}
  const motivos={CONTAGEM_FISICA:'Contagem física',QUEBRA:'Quebra',CONTAMINACAO:'Contaminação',
    CORRECAO:'Correção',VENCIMENTO:'Vencimento',REVERSAO_ABERTURA:'Reversão da abertura',OUTRO:'Outro'}
  const filtros={active:'Lotes ativos',uso:'Em uso',soon:'Vencem em até 30 dias',late:'Vencidos',
    zero:'Sem saldo',closed:'Arquivados',all:'Todos os lotes'}
  const dataBR=d=>d?localDate(d):'Não informada'
  const unit=()=>elNative('nativeUnit').selectedOptions[0].text
  const vazio=(e)=>e.saldo===0 && e.emUso===0
  const dias=(e,hoje)=>(Date.parse(e.prazo)-Date.parse(hoje))/86400000
  const perto=(e,hoje)=>e.prazo>=hoje && dias(e,hoje)<=30

  function button(parent,title,action,style='') {
    const el=appendText(parent,'button',title)
    el.type='button'
    el.className='hx-btn '+style
    el.onclick=action
    return el
  }

  function reset() {
    elNative('nativeWork').classList.remove('stock')
    nativeDialog.classList.remove('hx-drawer')
    elNative('stockTools').hidden=elNative('stockCategoryLabel').hidden=true
    loading()
  }

  function loading() {
    elNative('stockReview').hidden=true
    elNative('stockReview').replaceChildren()
    elNative('stockReview').open=false
    elNative('stockCount').textContent=''
    elNative('stockCsv').disabled=true
    elNative('stockCsv').onclick=null
    const pdfBtn=elNative('stockPdf')
    if (pdfBtn) { pdfBtn.disabled=true; pdfBtn.onclick=null }
  }

  function clearFilters() {
    elNative('nativeFilter').value='active'
    elNative('stockCategory').value=''
    elNative('nativeSearch').value=''
  }

  function start() {
    elNative('stockGroup').checked=false
    elNative('nativeWork').classList.add('stock')
    nativeDialog.classList.add('hx-drawer')
    elNative('stockTools').hidden=elNative('stockCategoryLabel').hidden=false
    elNative('nativeFilter').replaceChildren(...Object.entries(filtros).map(([k,v])=>new Option(v,k)))
    const category=elNative('stockCategory')
    category.replaceChildren(new Option('Todas',''),...categorias.map(c=>new Option(c,c)),new Option('Sem categoria','-'))
    category.onchange=renderNative
    elNative('nativeSearch').placeholder='Reagente, lote, fabricante ou local'
    clearFilters()
  }

  function situacao(item,hoje) {
    if (item.encerrado) return ['Arquivado','default']
    if (item.prazo<hoje) return ['Vencido','error']
    if (item.prazo===hoje) return ['Vence hoje','warning']
    if (perto(item,hoje)) return ['Vence em '+dias(item,hoje)+' d','warning']
    if (vazio(item)) return ['Sem saldo','warning']
    return [item.emUso?'Em uso':'Em estoque','success']
  }

  function exportar(rows,hoje) {
    const header=['Unidade','Reagente','Lote','Fabricante','Categoria','Fornecedor','Localização',
      'Temperatura','Recebimento','Abertura','Validade','Em estoque','Em uso','Situação']
    const body=rows.map(i=>[unit(),i.nome,i.codigo,i.fabricante,i.categoria,i.fornecedor,i.localizacao,
      i.temperatura,i.recebimento,i.abertura,i.prazo,i.saldo,i.emUso,situacao(i,hoje)[0]])
    // Usa a mesma proteção contra fórmulas e as mesmas convenções dos CSV de CQ.
    cqDownload([header,...body],'reagentes-'+hoje+'.csv')
  }

  const ocorrencias={cadastro:'Cadastro incompleto',datas:'Datas incompatíveis',situacao:'Situação incompatível',
    saldo_divergente:'Saldo divergente',revisao_origem:'Revisão solicitada na origem',chave_repetida:'Lote repetido',
    movimento_invalido:'Movimento inválido',saldo_invalido:'Saldo inválido',ordem_ambigua:'Ordem dos movimentos incerta'}
  const motivosLote=p=>p.motivos.split(',').map(m=>ocorrencias[m]||m).join(' · ')

  function fila(state) {
    const review=elNative('stockReview')
    const lotes=state.pendenciasEstoque
    if (!lotes.length || !review.hidden) return
    review.hidden=false
    const summary=appendText(review,'summary','Conciliação de estoque')
    const count=appendText(summary,'span',lotes.length+(lotes.length===1?' pendência':' pendências'))
    count.className='hx-tag'
    count.dataset.state='warning'
    appendText(review,'p','Os lotes em conferência ficam fora dos saldos, do controle de qualidade e do CSV.')
    if (!state.podeConciliar) appendText(review,'small','Seu perfil pode consultar as pendências. A incorporação exige permissão de conciliação.')
    const filter=campo(review,'escopo','Mostrar',['Todos','Ativos','Arquivados'],'Todos')
    filter.options[0].remove()
    filter.parentElement.className='hx-field'
    const rows=appendText(review,'div','')
    filter.onchange=()=>{
      rows.replaceChildren()
      for (const p of lotes) {
        if (filter.value!=='Todos' && p.arquivado!==(filter.value==='Arquivados')) continue
        const row=appendText(rows,'div','')
        row.className='hx-row lab-line'
        const info=appendText(row,'div','')
        appendText(info,'strong',[p.nome,p.codigo,p.fabricante].filter(Boolean).join(' · '))
        appendText(info,'small',motivosLote(p))
        const actions=appendText(row,'div','')
        actions.className='hx-group'
        appendText(actions,'span',p.arquivado?'Arquivado':'Ativo').className='hx-tag'
        if (state.podeConciliar) button(actions,'Conferir',()=>open(state,'conciliar',p),'plain')
      }
      if (!rows.childElementCount) appendText(rows,'p','Nenhuma pendência neste filtro.')
    }
    filter.onchange()
  }

  function render(state) {
    const {itens,hoje}=state
    fila(state)
    const match={
      active:e=>!e.encerrado,uso:e=>!e.encerrado && e.emUso>0,soon:e=>!e.encerrado && perto(e,hoje),
      late:e=>!e.encerrado && e.prazo<hoje,zero:e=>!e.encerrado && vazio(e),
      closed:e=>e.encerrado,all:()=>true
    }
    const stats=elNative('nativeStats')
    const filter=elNative('nativeFilter')
    stats.replaceChildren()
    for (const [key,label] of [['active','Lotes ativos'],['uso','Lotes em uso'],['soon','Vencem em até 30 dias'],['late','Vencidos']]) {
      const cell=button(stats,'',()=>{clearFilters();filter.value=key;render(state)})
      cell.setAttribute('aria-pressed',String(filter.value===key))
      appendText(cell,'span',label)
      appendText(cell,'strong',itens.filter(match[key]).length)
    }
    const category=elNative('stockCategory').value
    const query=normalized(elNative('nativeSearch').value.trim())
    const rows=itens.filter(e=>match[filter.value](e) && (!category || (e.categoria||'-')===category) &&
      normalized([e.nome,e.codigo,e.fabricante,e.localizacao,e.fornecedor].join(' ')).includes(query))
    const list=elNative('nativeList')
    list.replaceChildren()
    elNative('stockCount').textContent=rows.length+' de '+itens.length+(itens.length===1?' lote':' lotes')
    const csv=elNative('stockCsv')
    csv.disabled=!rows.length
    csv.onclick=()=>exportar(rows,hoje)
    const pdfBtn=elNative('stockPdf')
    if (pdfBtn) {
      pdfBtn.disabled=!itens.length
      pdfBtn.onclick=async()=>{
        pdfBtn.disabled=true
        try {
          const blob=await api(labsPath()+'relatorios/previa',{
            unidade:state.unidade,modelo:'reagentes_rastreabilidade',
            inicio:hoje.slice(0,8)+'01',fim:hoje
          },true)
          const link=document.createElement('a')
          link.href=URL.createObjectURL(blob)
          link.download='reagentes-'+hoje+'.pdf'
          link.click()
          setTimeout(()=>URL.revokeObjectURL(link.href),30000)
        } catch (err) {
          nativeFailure(err,elNative('nativeNotice'))
        } finally {
          if (pdfBtn.isConnected) pdfBtn.disabled=!itens.length
        }
      }
    }
    if (!rows.length) {
      appendText(list,'p',itens.length?'Nenhum registro corresponde aos filtros.':'Nenhum registro nesta unidade.')
      if (itens.length) button(list,'Ver todos os lotes',()=>{clearFilters();filter.value='all';render(state)},'lab-link')
      return
    }
    const grupos=new Map()
    for (const item of rows) {
      const key=item.nome.toLocaleUpperCase('pt-BR')
      if (!grupos.has(key)) grupos.set(key,[])
      grupos.get(key).push(item)
    }
    const agrupado=elNative('stockGroup')
    agrupado.onchange=renderNative
    if (agrupado.checked) {
      for (const lotes of grupos.values()) {
        const details=appendText(list,'details','')
        details.className='stock-group'
        const summary=appendText(details,'summary',lotes[0].nome)
        const n=lotes.length
        const count=key=>lotes.filter(match[key]).length
        const fechados=lotes.filter(i=>i.encerrado).length
        appendText(summary,'small',n+(n===1?' lote':' lotes')+' · Em uso '+count('uso')+
          ' · Vencidos '+count('late')+' · Arquivados '+fechados)
        for (const item of lotes) linha(details,item)
      }
    } else for (const item of rows) linha(list,item)

    function linha(list,item) {
      const row=appendText(list,'article','')
      row.className='stock-row'
      row.setAttribute('aria-label',item.nome+' · '+item.codigo)
      const info=appendText(row,'div','')
      appendText(info,'strong',item.nome)
      appendText(info,'small',['Lote '+item.codigo,item.fabricante].filter(Boolean).join(' · '))
      if (item.localizacao) appendText(info,'small',item.localizacao)
      const [label,status]=situacao(item,hoje)
      const deadline=appendText(row,'div','')
      const tag=appendText(deadline,'span',label)
      tag.className='hx-tag'
      tag.dataset.state=status
      appendText(deadline,'small','Validade '+dataBR(item.prazo))
      saldos(row,item.saldo,item.emUso)
      const actions=appendText(row,'div','')
      actions.className='lab-actions'
      const quick=item.encerrado?'reabrir':item.prazo<hoje?'historico':
        item.emUso?'consumo':item.saldo?'abrir':'entrada'
      button(actions,titulos[quick],()=>open(state,quick,item),'lab-link')
      button(actions,'Detalhes',()=>open(state,'detalhes',item))
    }
  }

  function saldos(host,stock,opened) {
    const block=appendText(host,'div','')
    block.className='stock-totals'
    for (const [label,n] of [['Em estoque',stock],['Em uso',opened]]) {
      const cell=appendText(block,'div','')
      appendText(cell,'small',label)
      appendText(cell,'strong',n)
    }
    return block
  }

  function detalhes(state,item,host) {
    const expired=item.prazo<state.hoje
    const action=(key)=>button(group,titulos[key],()=>open(state,key,item))
    const group=appendText(host,'div','')
    group.className='stock-operations'
    if (!item.encerrado) {
      if (item.emUso) action('consumo')
      if (!expired && item.saldo) action('abrir')
      if (!expired) action('entrada')
      if (!expired && item.emUso) action('fechar')
    }
    action('ajuste')
    action('historico')
    const list=appendText(host,'dl','')
    for (const [key,value] of [['Validade',dataBR(item.prazo)],['Categoria',item.categoria],['Fabricante',item.fabricante],
      ['Localização',item.localizacao],['Armazenamento',item.temperatura],['Fornecedor',item.fornecedor],
      ['Recebimento',dataBR(item.recebimento)],['Abertura',dataBR(item.abertura)]]) {
      const block=appendText(list,'div','')
      appendText(block,'dt',key)
      appendText(block,'dd',value||'—')
    }
    const controls=appendText(host,'div','')
    controls.className='stock-operations'
    if (!item.encerrado) {
      button(controls,'Editar lote',()=>open(state,'editar',item))
      button(controls,'Imprimir etiqueta',()=>etiqueta(item))
    }
    const key=item.encerrado?'reabrir':'encerrar'
    button(controls,titulos[key],()=>open(state,key,item))
    cqRastrearLote(state,item,host)
  }

  function etiqueta(item) {
    const label=appendText(document.body,'section','')
    label.id='stockLabel'
    appendText(label,'small',[elNative('productName').textContent,unit()].join(' · '))
    appendText(label,'h2',item.nome)
    appendText(label,'strong','Lote '+item.codigo+' · Validade '+dataBR(item.prazo))
    appendText(label,'p',[item.fabricante,item.temperatura,item.localizacao].filter(Boolean).join(' · '))
    appendText(label,'p','Abertura '+(item.abertura?dataBR(item.abertura):'____/____/________'))
    if (item.prazo<nativeSession.hoje) appendText(label,'strong','VENCIDO')
    try {window.print()} finally {label.remove()}
  }

  function campo(parent,key,title,type='text',value='',required=false) {
    const label=appendText(parent,'label',title)
    const field=appendText(label,Array.isArray(type)?'select':'input','')
    field.name=key
    field.required=required
    if (Array.isArray(type)) {
      field.replaceChildren(new Option(required?'Selecione':'Não informado',''),...type.map(v=>new Option(v,v)))
    } else {
      field.type=type
      if (type==='text') field.maxLength=({nome:255,codigo:255,nota:240})[key]||128
      if (type==='date') {
        field.min='1900-01-01'
        field.max=key==='prazo'?'9999-12-31':nativeSession.hoje
      }
      if (type==='number') {field.min='0';field.max='100000000';field.step='1'}
    }
    field.value=value??''
    return field
  }

  function ficha(host,item) {
    campo(host,'nome','Reagente','text',item?.nome,true)
    const grid=appendText(host,'div','')
    grid.className='stock-pair'
    campo(grid,'codigo','Lote','text',item?.codigo,true)
    const deadline=campo(grid,'prazo','Validade','date',item?.prazo,true)
    if (!item || item.origemId) {
      campo(grid,'quantidade','Em estoque','number',item?item.saldo:0,true)
      campo(grid,'emUso','Em uso','number',item?item.emUso:0,true)
    }
    campo(grid,'fabricante','Fabricante','text',item?.fabricante,true)
    campo(grid,'categoria','Categoria',categorias,item?.categoria,true)
    campo(grid,'localizacao','Localização','text',item?.localizacao,true)
    campo(grid,'temperatura','Armazenamento',temperaturas,item?.temperatura,true)
    campo(host,'fornecedor','Fornecedor','text',item?.fornecedor)
    const dates=appendText(host,'div','')
    dates.className='stock-pair'
    const received=campo(dates,'recebimento','Recebimento','date',item?.recebimento)
    const opened=campo(dates,'abertura','Abertura','date',item?.abertura)
    if (item?.origemId) {
      received.required=Boolean(item.recebimento)
      const uso=grid.querySelector('[name=emUso]')
      uso.oninput=()=>{opened.required=Boolean(item.abertura) || uso.valueAsNumber>0}
      uso.oninput()
    }
    function limits() {
      opened.min=received.value||'1900-01-01'
      opened.max=deadline.value && deadline.value<nativeSession.hoje?deadline.value:nativeSession.hoje
    }
    deadline.oninput=received.oninput=limits
    limits()
  }

  function movimento(host,key,item,event,today) {
    const expired=item.prazo<today
    const hints={
      abrir:'Transfere uma unidade do estoque para uso.',
      fechar:'Devolve uma unidade em uso ao estoque. Confirme que a abertura foi lançada por engano.',
      entrada:'Acrescenta unidades fechadas ao estoque.',
      consumo:'Baixa unidades que estavam em uso.',
      ajuste:'Informe os dois saldos após a contagem física.',
      encerrar:'O lote será retirado da lista de ativos. Os saldos e o histórico serão preservados.',
      reabrir:'O lote voltará à lista de ativos com os mesmos saldos.',
      estornar:event?'O movimento de revisão '+event.revisao+' será compensado. O lançamento original continuará no histórico.':''
    }
    appendText(host,'p',hints[key])
    if (['entrada','consumo'].includes(key)) {
      const amount=campo(host,'quantidade','Quantidade em unidades','number',1,true)
      amount.min=1
      if (key==='consumo') amount.max=item.emUso
    } else if (key==='ajuste') {
      campo(host,'quantidade','Novo saldo em estoque','number',item.saldo,true)
      campo(host,'emUso','Novo saldo em uso','number',item.emUso,true)
    }
    const date=campo(host,'data','Data do movimento','date',today,true)
    if (item.recebimento) date.min=item.recebimento
    if (['entrada','abrir','fechar','consumo','ajuste'].includes(key)) {
      const descarte=key==='consumo' && expired
      const required=descarte || key==='ajuste'
      const field=campo(host,'motivo',required?'Motivo obrigatório':'Motivo (opcional)',[],'',required)
      for (const [value,label] of Object.entries(motivos)) {
        if (!descarte || ['VENCIMENTO','OUTRO'].includes(value)) field.add(new Option(label,value))
      }
      if (key==='fechar') field.value='REVERSAO_ABERTURA'
    }
    return key==='estornar'
  }

  async function historico(state,item,host,task) {
    host.textContent='Consultando…'
    try {
      const events=await api(state.path+'/'+item.id+'/historico?unidade='+state.unidade)
      if (nativeSession!==state || task!==state.task || !nativeDialog.open) return
      host.replaceChildren()
      for (const event of events) {
        const entry=appendText(host,'article','')
        const title=titulos[event.acao]||event.acao||'Movimento de origem'
        appendText(entry,'strong',title+(event.quantidade?' · '+event.quantidade+' un.':'')+
          (event.estornoDe?' · revisão '+event.estornoDe:''))
        const origem=event.revisao==null?'LabBio':'Revisão '+event.revisao
        appendText(entry,'small',origem+' · '+(event.autor||'Autoria não informada')+' · '+(event.instante?new Date(event.instante).toLocaleString('pt-BR'):'Horário não informado'))
        if (event.revisao==null) {
          appendText(entry,'small','Antes do movimento · Em estoque '+(event.antesFechadas??'não informado')+' · Em uso '+(event.antesAbertas??'não informado'))
          if (!event.data) appendText(entry,'small','Data do movimento não informada')
        }
        if (event.data) appendText(entry,'small','Data do movimento '+dataBR(event.data))
        if (event.saldo!=null) appendText(entry,'small','Em estoque '+event.saldo+' · Em uso '+event.emUso)
        if (event.acao==='editar') appendText(entry,'small',[event.nome,event.codigo,event.fabricante,dataBR(event.prazo)].filter(Boolean).join(' · '))
        if (event.motivo) appendText(entry,'small',motivos[event.motivo]||event.motivo)
        if (event.nota) appendText(entry,'p',event.nota)
        if (!item.encerrado && event.estornavel) {
          button(entry,'Estornar movimento',()=>open(state,'estornar',item,event),'lab-link')
        }
      }
      if (!events.length) appendText(host,'p','Nenhum movimento neste lote.')
    } catch (error) {
      if (state===nativeSession && task===state.task) nativeFailure(error,host)
    }
  }

  function open(state,key,item,event) {
    if (state!==nativeSession) return
    const task={acao:key,envio:crypto.randomUUID(),unidade:state.unidade,id:item?.id,
      revisao:item?.revisao,estornoDe:event?.revisao}
    state.task=task
    const fields=elNative('nativeFields')
    fields.replaceChildren()
    elNative('actionHeading').textContent=titulos[key]
    elNative('actionContext').textContent=[unit(),item?.nome,item?.codigo].filter(Boolean).join(' · ')
    elNative('nativeError').textContent=''
    const submit=elNative('commitNative')
    submit.disabled=false
    submit.hidden=['historico','detalhes'].includes(key)
    submit.textContent=['criar','editar'].includes(key)?'Salvar':titulos[key]
    if (key==='conciliar') {
      task.origem=item.origemId
      elNative('actionHeading').textContent='Conferir lote'
      submit.textContent=item.arquivado?'Incorporar ao arquivo':'Incorporar ao estoque'
      const aviso=appendText(fields,'div',motivosLote(item))
      aviso.className='hx-notice'
      aviso.dataset.state='warning'
      appendText(fields,'strong','LabBio · '+new Date(item.corte).toLocaleDateString('pt-BR'))
      appendText(fields,'small',item.arquivado?'O lote permanecerá arquivado.':'Confira o cadastro e confirme os saldos com a unidade.')
      saldos(fields,item.saldo??'—',item.emUso??'—')
      const original=appendText(fields,'details','')
      original.className='hx-review'
      appendText(original,'summary','Ver cadastro de origem')
      const dados=appendText(original,'dl','')
      for (const [label,value] of [['Reagente',item.nome],['Lote',item.codigo],['Fabricante',item.fabricante],
          ['Situação',item.situacao?.replaceAll('_',' ')],['Categoria',item.categoria],['Armazenamento',item.temperatura],
          ['Localização',item.localizacao],['Fornecedor',item.fornecedor],['Recebimento',dataBR(item.recebimento)],
          ['Abertura',dataBR(item.abertura)],['Validade',dataBR(item.prazo)]]) {
        const line=appendText(dados,'div','')
        appendText(line,'dt',label)
        appendText(line,'dd',value||'—')
      }
      appendText(fields,'h3','Dados conferidos')
      ficha(fields,item)
      campo(fields,'nota','Justificativa da conciliação','text','',true)
      const label=appendText(fields,'label','')
      label.className='hx-confirm'
      const confirm=appendText(label,'input','')
      confirm.type='checkbox'
      confirm.name='confirmar'
      confirm.required=true
      label.append('Conferi a identificação, as datas e os dois saldos. O registro original será preservado.')
    } else if (item) saldos(fields,item.saldo,item.emUso)
    if (key==='detalhes') detalhes(state,item,fields)
    else if (key!=='historico' && key!=='conciliar') {
      let reason=false
      if (key==='criar' || key==='editar') ficha(fields,item)
      else reason=movimento(fields,key,item,event,state.hoje)
      campo(fields,'nota',reason?'Motivo obrigatório':'Observação (opcional)','text','',reason)
    }
    if (!nativeDialog.open) nativeDialog.showModal()
    nativeDialog.scrollTop=0
    if (key==='historico') return historico(state,item,fields,task)
    fields.querySelector('input,button')?.focus({preventScroll:true})
  }

  function prepare(values) {
    for (const k of ['quantidade','emUso']) if (k in values) values[k]=Number(values[k])
    for (const k of ['recebimento','abertura']) if (values[k]==='') values[k]=null
  }

  return {reset,start,clearFilters,loading,render,open,prepare}
})()
