'use strict'

// Usa a seleção de empresa/unidade e o ciclo de sessão das demais rotinas do portal.
const manutencao=(()=>{
  const titulos={criar:'Agendar manutenção',editar:'Editar ficha',agendar:'Reagendar',encerrar:'Concluir manutenção',
    reabrir:'Nova manutenção',cancelar:'Cancelar ficha',restaurar:'Restaurar ficha',historico:'Histórico',ficha:'Ficha do equipamento'}
  const filtros={all:'Todas as fichas',active:'Agendadas',late:'Em atraso',today:'Hoje',
    week:'Próximos 7 dias',month:'Próximos 30 dias',closed:'Concluídas',cancelled:'Canceladas'}
  const tipos=['Preventiva','Corretiva','Calibração']
  const dias=(i,hoje)=>(Date.parse(i.prazo)-Date.parse(hoje))/86400000
  const unidade=()=>elNative('nativeUnit').selectedOptions[0].text
  const campoData=valor=>valor?localDate(valor):'Não informada'

  function botao(host,label,action,variant='') {
    const b=appendText(host,'button',label)
    b.className='hx-btn '+variant
    b.type='button'
    b.onclick=action
    return b
  }

  function loading() {
    const tools=elNative('maintenanceTools')
    tools.replaceChildren()
    tools.hidden=true
  }

  function reset() {
    loading()
    elNative('nativeWork').classList.remove('maintenance')
    nativeDialog.classList.remove('hx-drawer','maintenance-drawer')
    elNative('commitNative').classList.remove('danger')
    elNative('commitNative').classList.add('primary')
  }

  function start() {
    elNative('nativeWork').classList.add('maintenance')
    nativeDialog.classList.add('hx-drawer','maintenance-drawer')
    elNative('nativeFilter').replaceChildren(...Object.entries(filtros).map(([k,v])=>new Option(v,k)))
    elNative('nativeSearch').placeholder='Equipamento, patrimônio, série ou técnico'
  }

  function situacao(item,hoje) {
    if (item.anulada) return ['Cancelada','default']
    if (item.encerrado) return ['Concluída','success']
    const prazo=dias(item,hoje)
    if (prazo<0) return ['Em atraso','error']
    if (prazo===0) return ['Hoje','warning']
    if (prazo<=7) return ['Em '+prazo+(prazo===1?' dia':' dias'),'warning']
    if (prazo<=30) return ['Agendada em '+prazo+' dias','default']
    return ['Agendada','success']
  }

  function exportar(state,rows) {
    if (state!==nativeSession) return
    const header=['Unidade','Equipamento','Patrimônio','Fabricante','Modelo','Série','Localização',
      'Tipo','Técnico','Última realização','Próxima manutenção','Situação']
    const body=rows.map(i=>[unidade(),i.nome,i.codigo,i.fabricante,i.modelo,i.serie,i.localizacao,
      i.tipo,i.tecnico,i.realizada,i.encerrado?'':i.prazo,situacao(i,state.hoje)[0]])
    cqDownload([header,...body],'manutencao-'+state.hoje+'.csv')
  }

  function render(state) {
    const {itens,hoje}=state
    const match={
      all:()=>true,active:i=>!i.encerrado,late:i=>!i.encerrado && i.prazo<hoje,
      today:i=>!i.encerrado && i.prazo===hoje,week:i=>!i.encerrado && i.prazo>hoje && dias(i,hoje)<=7,
      month:i=>!i.encerrado && i.prazo>hoje && dias(i,hoje)<=30,
      closed:i=>i.encerrado && !i.anulada,cancelled:i=>i.anulada
    }
    const stats=elNative('nativeStats')
    const filter=elNative('nativeFilter')
    stats.replaceChildren()
    for (const key of ['late','today','week']) {
      const cell=botao(stats,'',()=>{
        elNative('nativeSearch').value=''
        filter.value=key
        render(state)
        stats.querySelector('[aria-pressed="true"]').focus({preventScroll:true})
      },'plain')
      cell.setAttribute('aria-pressed',String(filter.value===key))
      appendText(cell,'span',filtros[key])
      appendText(cell,'strong',itens.filter(match[key]).length)
    }
    const search=normalized(elNative('nativeSearch').value.trim())
    const rows=itens.filter(i=>match[filter.value](i) && normalized([i.nome,i.codigo,i.fabricante,
      i.modelo,i.serie,i.localizacao,i.tipo,i.tecnico].join(' ')).includes(search))
    const list=elNative('nativeList')
    list.replaceChildren()
    const tools=elNative('maintenanceTools')
    tools.hidden=false
    tools.replaceChildren()
    appendText(tools,'small',rows.length+' de '+itens.length+(itens.length===1?' ficha':' fichas')).setAttribute('role','status')
    botao(tools,'Exportar CSV',()=>exportar(state,rows)).disabled=!rows.length
    if (!rows.length) {
      appendText(list,'p',itens.length?'Nenhum registro corresponde aos filtros.':'Nenhum registro nesta unidade.')
      if (itens.length) botao(list,'Limpar filtros',()=>{
        elNative('nativeSearch').value=''
        filter.value='all'
        render(state)
        elNative('nativeSearch').focus()
      },'plain')
    }
    for (const item of rows) {
      const row=appendText(list,'article','')
      row.className='maintenance-row'
      row.setAttribute('aria-label',item.nome+' · '+item.codigo)
      const info=appendText(row,'div','')
      botao(info,item.nome,()=>open(state,'ficha',item),'plain lab-link').setAttribute('aria-label','Ficha de '+item.nome)
      appendText(info,'small',[item.codigo,item.localizacao].filter(Boolean).join(' · '))
      if (item.tipo!=='Não informado' || item.tecnico)
        appendText(info,'small',[item.tipo,item.tecnico].filter(Boolean).join(' · '))
      const status=appendText(row,'div','')
      const [texto,signal]=situacao(item,hoje)
      const tag=appendText(status,'span',texto)
      tag.className='hx-tag'
      tag.dataset.state=signal
      const label=item.encerrado?'Última realização '+campoData(item.realizada):'Previsão '+localDate(item.prazo)
      appendText(status,'small',label)
      const actions=appendText(row,'div','')
      actions.className='hx-group'
      const action=(key,label=titulos[key])=>botao(actions,label,()=>open(state,key,item),'plain')
      if (item.anulada) {
        if (state.podeCancelar) action('restaurar','Restaurar')
      } else if (item.encerrado) action('reabrir')
      else {
        action('encerrar','Concluir')
        action('agendar')
      }
      action('historico')
    }
  }

  function field(host,key,title,type='text',value='',required=false,limit=100) {
    const label=appendText(host,'label',title)
    label.className='hx-field'
    const input=appendText(label,type==='select'?'select':'input','')
    input.name=key
    input.required=required
    if (type==='select') {
      for (const tipo of tipos) input.add(new Option(tipo,tipo))
    } else {
      input.type=type
      if (type==='text') input.maxLength=limit
      if (type==='date') {
        input.min='1900-01-01'
        input.max=key==='data'?nativeSession.hoje:'9999-12-31'
      }
    }
    input.value=value??''
    return input
  }

  function dupla(host) {
    const pair=appendText(host,'div','')
    pair.className='maintenance-pair'
    return pair
  }

  function detalhes(state,item,fields) {
    const dl=appendText(fields,'dl','')
    for (const [label,value] of [['Patrimônio',item.codigo],['Fabricante',item.fabricante],['Modelo',item.modelo],
      ['Número de série',item.serie],['Localização',item.localizacao],['Manutenção',item.tipo],
      ['Técnico',item.tecnico],['Última realização',campoData(item.realizada)],
      ['Próxima data',item.encerrado?'Sem agendamento':localDate(item.prazo)],['Situação',situacao(item,state.hoje)[0]]]) {
      const block=appendText(dl,'div','')
      appendText(block,'dt',label)
      appendText(block,'dd',value||'—')
    }
    const actions=appendText(fields,'div','')
    actions.className='hx-group'
    const action=key=>botao(actions,titulos[key],()=>open(state,key,item))
    if (!item.anulada) action('editar')
    action('historico')
    if (state.podeCancelar) action(item.anulada?'restaurar':'cancelar')
  }

  async function historico(state,item,fields,task) {
    fields.textContent='Consultando…'
    try {
      const eventos=await api(state.path+'/'+item.id+'/historico?unidade='+state.unidade)
      if (state!==nativeSession || task!==state.task || !nativeDialog.open) return
      fields.replaceChildren()
      const titulosEvento={criar:'Ficha criada',editar:'Ficha atualizada',agendar:'Reagendamento',
        encerrar:'Manutenção concluída',reabrir:'Nova manutenção',cancelar:'Ficha cancelada',restaurar:'Ficha restaurada'}
      for (const e of eventos) {
        const entry=appendText(fields,'article','')
        appendText(entry,'strong',titulosEvento[e.acao]||e.acao)
        appendText(entry,'small','Revisão '+e.revisao+' · '+e.autor+' · '+new Date(e.instante).toLocaleString('pt-BR'))
        if (e.data) appendText(entry,'small','Realizada em '+localDate(e.data))
        if (!e.encerrado) appendText(entry,'small','Previsão '+localDate(e.prazo))
        if (e.tipo) appendText(entry,'small',[e.tipo,e.tecnico].filter(Boolean).join(' · '))
        if (e.nome && ['editar','criar'].includes(e.acao))
          appendText(entry,'small',[e.nome,e.codigo,e.fabricante,e.modelo,e.serie,e.localizacao].filter(Boolean).join(' · '))
        if (e.nota) appendText(entry,'p',e.nota)
      }
      if (!eventos.length) appendText(fields,'p','Nenhuma manutenção registrada.')
    } catch (error) {
      if (state===nativeSession && task===state.task) nativeFailure(error,fields)
    }
  }

  function formulario(host,key,item,hoje,maquinas=[]) {
    if (key==='cancelar') {
      appendText(host,'p','A ficha sairá da agenda e dos alertas. O histórico será mantido e a administração poderá restaurá-la.')
    } else {
      if (key==='criar' || key==='editar') {
        const nomeInput=field(host,'nome','Equipamento','text',item?.nome,true)
        if (maquinas.length) {
          const listId='maintenanceInterfaceList'
          let dl=document.getElementById(listId)
          if (!dl) { dl=document.createElement('datalist'); dl.id=listId; host.append(dl) }
          else { dl.replaceChildren(); host.append(dl) }
          for (const m of maquinas) {
            const opt=document.createElement('option')
            opt.value=m.nome
            if (m.modelo || m.localizacao) opt.label=[m.modelo,m.localizacao].filter(Boolean).join(' · ')
            dl.append(opt)
          }
          nomeInput.setAttribute('list',listId)
          nomeInput.placeholder='Selecione uma máquina do interfaceamento ou digite'
        }
        const ficha=dupla(host)
        field(ficha,'codigo','Patrimônio','text',item?.codigo,true,60)
        const locInput=field(ficha,'localizacao','Localização','text',item?.localizacao,false,128)
        const fabInput=field(ficha,'fabricante','Fabricante','text',item?.fabricante,false,128)
        const modInput=field(ficha,'modelo','Modelo','text',item?.modelo)
        field(host,'serie','Número de série','text',item?.serie)
        if (maquinas.length) {
          nomeInput.addEventListener('change',()=>{
            const match=maquinas.find(m=>m.nome.toLowerCase()===nomeInput.value.trim().toLowerCase())
            if (!match) return
            if (!locInput.value && match.localizacao) locInput.value=match.localizacao
            if (!modInput.value && match.modelo) modInput.value=match.modelo
            if (!fabInput.value && match.modelo==='COBAS MIRA') fabInput.value='Roche'
          })
        }
      }
      const info=dupla(host)
      field(info,'tipo','Tipo de manutenção','select',tipos.includes(item?.tipo)?item.tipo:tipos[0],true)
      field(info,'tecnico','Técnico','text',item?.tecnico)
      if (key!=='editar') {
        const dates=dupla(host)
        let realizada
        if (key==='encerrar' || key==='criar') {
          realizada=field(dates,'data',key==='criar'?'Última realização (opcional)':'Data de realização',
            'date',key==='criar'?'':hoje,key==='encerrar')
          if (item?.realizada) realizada.min=item.realizada
        }
        const prevista=field(dates,'prazo',key==='encerrar'?'Próxima (opcional)':'Data prevista','date',
          key==='agendar'?item.prazo:'',key!=='encerrar')
        function validar() {
          const ultima=realizada?.value||item?.realizada
          prevista.setCustomValidity(ultima && prevista.value && prevista.value<=ultima?
            'A próxima data deve ser posterior à realização.':'')
          if (key==='criar') prevista.required=!realizada.value
        }
        prevista.oninput=validar
        if (realizada) realizada.oninput=validar
        validar()
      }
    }
    const motivo=['restaurar','cancelar'].includes(key)
    field(host,'nota',motivo?'Motivo obrigatório':'Observação (opcional)','text','',motivo,240)
  }

  function open(state,key,item) {
    if (state!==nativeSession) return
    const task={envio:crypto.randomUUID(),unidade:state.unidade,acao:key,id:item?.id,revisao:item?.revisao}
    state.task=task
    const fields=elNative('nativeFields')
    fields.replaceChildren()
    elNative('actionHeading').textContent=titulos[key]
    elNative('actionContext').textContent=[unidade(),item?.nome,item?.codigo].filter(Boolean).join(' · ')
    elNative('nativeError').textContent=''
    const submit=elNative('commitNative')
    submit.hidden=['ficha','historico'].includes(key)
    submit.disabled=false
    submit.classList.toggle('danger',key==='cancelar')
    submit.classList.toggle('primary',key!=='cancelar')
    submit.textContent=['criar','editar'].includes(key)?'Salvar':titulos[key]
    if (key==='ficha') detalhes(state,item,fields)
    else if (key!=='historico') formulario(fields,key,item,state.hoje,state.maquinasInterfaceamento||[])
    if (!nativeDialog.open) nativeDialog.showModal()
    nativeDialog.scrollTop=0
    if (key==='historico') return historico(state,item,fields,task)
    fields.querySelector('input,select,button')?.focus({preventScroll:true})
  }

  function prepare(values) {
    for (const key of ['data','prazo']) if (values[key]==='') values[key]=null
  }

  return {start,reset,loading,open,prepare,render}
})()
