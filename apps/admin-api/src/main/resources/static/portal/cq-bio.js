'use strict'

// O contexto e o controle de requisições são compartilhados com as demais áreas.
async function cqBioWorkspace(current,request) {
  const root=cq('Content'), today=current.state.hoje
  const write=cqCan('registrar'), add=cqAdd, num=cqNumber, date=localDate
  const from=cq('From'), to=cq('To')
  from.value ||= today
  to.value ||= today
  cq('Ref').parentElement.hidden=true
  const range='&inicio='+from.value+'&fim='+to.value
  const [catalog,refs,exams,history]=await Promise.all([
    api(cqPath('materiais')+range), api(cqPath('referencias')),api(cqPath('exames')),
    api(cqPath('historico')+'&area=bioquimica'+range)
  ])
  if(request!==cqRequest || current!==cqState) return
  const {materiais,maquinas,codigos,acoes}=catalog
  current.refs=refs.filter(r=>r.area==='bioquimica')
  current.exams=exams
  const bio=current.refs, byRef=new Map(bio.map(r=>[r.id,r]))
  const eligible=(r,d)=>r.inicio<=d && (!r.fim || r.fim>=d)
  const identity=r=>r.nome+' — '+r.nivel
  const period=r=>date(r.inicio)+(r.fim?' até '+date(r.fim):' · Em aberto')
  const machineName=id=>maquinas.find(m=>m.id===id)?.nome || 'Equipamento inativo'
  const rows=history.filter(h=>byRef.has(h.referencia))
  const summary=cq('Summary')
  current.ref=current.series=null
  root.replaceChildren()
  root.classList.add('cqb-content')
  cq('Work').classList.toggle('cqb-daily',cqTab==='medicoes')

  function btn(host,label,action,primary=false) {
    const b=cqButton(host,label,async()=>{
      if(b.disabled) return
      b.disabled=true
      try {await action()} catch(e) {cqNotice(e.message)} finally {b.disabled=false}
    })
    b.className='hx-btn'+(primary?' primary':'')
    return b
  }
  function input(host,key,label,type='text',value='',required=true,max=100) {
    const i=cqField(host,key,label,type,value,max,required)
    i.parentElement.className='hx-field'
    return i
  }
  function select(host,key,label,items,empty='',value='') {
    const i=input(host,key,label,'select','',!empty)
    i.add(new Option(empty||'Selecione',''))
    for(const [id,name] of items) i.add(new Option(name,id))
    i.value=value
    return i
  }
  function dialog(title) {
    const d=add(cq('Work'),'dialog','','hx-dialog cqb')
    const back=document.activeElement
    d.addEventListener('close',()=>{if(back?.isConnected && !document.querySelector('dialog[open]')) back.focus()},{once:true})
    d.setAttribute('aria-label',title)
    d.addEventListener('close',()=>d.remove(),{once:true})
    const head=add(d,'div','','hx-row')
    add(head,'h2',title)
    btn(head,'Fechar',()=>d.close())
    d.showModal()
    return d
  }
  function form(title,path,save) {
    const d=dialog(title), f=add(d,'form',''),fields=add(f,'div','','cq-grid')
    const error=add(f,'p','','cqb-error')
    error.setAttribute('role','alert')
    const actions=add(f,'div','','hx-actions')
    btn(actions,'Cancelar',()=>d.close())
    const submit=add(actions,'button','Salvar','hx-btn primary')
    submit.type='submit'
    f.onsubmit=async e=>{
      e.preventDefault()
      if(submit.disabled || current!==cqState) return
      submit.disabled=true
      try {
        const data=Object.fromEntries(new FormData(f))
        for(const i of f.querySelectorAll('input[type=number]')) data[i.name]=i.value===''?null:i.valueAsNumber
        const body=save(data)
        if(!body) return
        await api(cqPath(path),body)
        d.close()
        if(current===cqState) await cqLoad(null,'Registro salvo.')
      } catch(e) {error.textContent=e.message}
      finally {submit.disabled=false}
    }
    return fields
  }
  function table(host,headers) {
    const wrap=add(host,'div','','cqb-table')
    const t=add(wrap,'table',''),head=add(add(t,'thead',''),'tr','')
    for(const h of headers) add(head,'th',h).scope='col'
    const body=add(t,'tbody','')
    return values=>{
      const tr=add(body,'tr','')
      return values.map((v,i)=>{
        const cell=add(tr,'td',v)
        cell.dataset.label=headers[i]
        return cell
      })
    }
  }

  function editExam(e) {
    const fields=form(e?'Editar nome na máquina':'Novo exame','exame-maquina',x=>({
      ...x,exame:e?.id,revisao:e?.revisao||0,maquina:x.maquina||null,inicio:x.inicio||null
    }))
    input(fields,'nome','Nome do exame','text',e?.nome).readOnly=!!e
    const code=input(fields,'nomeExameMaquina','Nome do exame na máquina','text','',false,40)
    input(fields,'medida','Unidade de medida','text',e?.medida).readOnly=!!e
    const machine=select(fields,'maquina','Equipamento',maquinas.map(m=>[m.id,m.nome]),e?'':'Somente manual',maquinas.length===1?maquinas[0].id:'')
    input(fields,'inicio','Válido a partir de','date',today)
    const hint=add(fields,'small','')
    machine.onchange=()=>{
      code.required=!!machine.value
      const c=codigos.find(c=>c.exame===e?.id && c.maquina===machine.value && !c.fim)
      hint.textContent=c?'Código atual '+c.codigo+' desde '+date(c.inicio)+'. Informe a vigência do novo código.':'Use a grafia impressa no equipamento, incluindo os números.'
    }
    machine.onchange()
  }
  function newMaterial() {
    const fields=form('Novo material de controle','materiais',x=>{
      const canal=x.canal?Number(x.canal):null
      const old=materiais.find(m=>m.maquina===x.maquina && m.canal===canal && !m.fim)
      if(old && !confirm('Encerrar o vínculo e as referências de '+old.nome+' · '+old.lote+' na véspera de '+date(x.inicio)+'?')) return
      return {...x,maquina:x.maquina||null,canal,substituir:old?.id,validade:new Date(Date.UTC(+x.validade.slice(0,4),+x.validade.slice(5),0)).toISOString().slice(0,10)}
    })
    input(fields,'nome','Nome do material','text','',true,60)
    input(fields,'fabricante','Fabricante')
    input(fields,'lote','Lote')
    input(fields,'validade','Validade original (mês e ano)','month')
    input(fields,'inicio','Início de uso','date',today)
    const machine=select(fields,'maquina','Equipamento',maquinas.map(m=>[m.id,m.nome]),'Entrada manual',maquinas.length===1?maquinas[0].id:'')
    const canal=select(fields,'canal','Controle no equipamento',[[1,'PRO IN 1'],[2,'PRO IN 2']])
    const equipment=input(fields,'equipamento','Equipamento (opcional)','text','',false)
    machine.onchange=()=>{
      canal.required=!!machine.value
      canal.disabled=canal.parentElement.hidden=!machine.value
      equipment.parentElement.hidden=!!machine.value
    }
    machine.onchange()
  }
  function version(m,r) {
    const fields=form(r?'Alterar parâmetros':'Adicionar exame ao material','versoes',x=>({
      ...x,fim:x.fim||null,exame:r?.exameId||x.exame,material:m.id,anterior:r?.id
    }))
    add(fields,'strong',m.nome+' · '+m.lote)
    if(r) add(fields,'span',r.nome+' · '+r.medida)
    else select(fields,'exame','Exame',exams.filter(e=>e.ativo).map(e=>[e.id,e.nome+' · '+e.medida]))
    input(fields,'alvo','Valor-alvo (média)','number',r?.alvo)
    input(fields,'dp','Desvio padrão','number',r?.dp).min='0.00000001'
    const start=input(fields,'inicio','Válido a partir de','date',r && r.inicio>=today?new Date(Date.parse(r.inicio)+86400000).toISOString().slice(0,10):m.inicio>today?m.inicio:today)
    input(fields,'fim','Válido até (opcional)','date','',false)
    if(r){
      input(fields,'motivo','Motivo da alteração')
      const note=add(fields,'small','')
      start.onchange=()=>{note.textContent='A versão iniciada em '+date(r.inicio)+' termina na véspera de '+date(start.value)+'. Leituras já gravadas preservam os parâmetros originais.'}
      start.onchange()
    }
  }
  if(cqTab==='referencias'){
    const tabs=add(summary,'div','','cqb-subtabs')
    tabs.setAttribute('role','tablist')
    tabs.setAttribute('aria-label','Materiais e referências')
    const sections=[
      ['exames','Exames',showExams],
      ['referencias','Referências',showReferences],
      ['historico','Histórico',showHistory]
    ]
    const panels=sections.map(([id,label,render])=>{
      const tab=cqButton(tabs,label,()=>activate(id))
      const panel=add(root,'section','')
      tab.id='cqb-tab-'+id
      panel.id='cqb-panel-'+id
      tab.setAttribute('role','tab')
      tab.setAttribute('aria-controls',panel.id)
      panel.setAttribute('role','tabpanel')
      panel.setAttribute('aria-labelledby',tab.id)
      panel.tabIndex=0
      return {id,tab,panel,render}
    })
    function activate(id) {
      current.bioSection=id
      for(const item of panels){
        const selected=item.id===id
        item.tab.setAttribute('aria-selected',String(selected))
        item.tab.tabIndex=selected?0:-1
        item.panel.hidden=!selected
        if(selected && !item.panel.childElementCount) item.render(item.panel)
      }
    }
    tabs.onkeydown=e=>{
      const i=panels.findIndex(item=>item.tab===e.target)
      const n=panels.length
      const next={ArrowRight:(i+1)%n,ArrowLeft:(i+n-1)%n,Home:0,End:n-1}[e.key]
      if(next===undefined) return
      e.preventDefault()
      activate(panels[next].id)
      panels[next].tab.focus()
    }
    activate(current.bioSection||'exames')
    return
  }

  function showExams(panel) {
    const tools=add(panel,'div','','hx-row cqb-catalog')
    const search=input(tools,'busca','Pesquisar por nome ou código','search',current.bioSearch||'',false)
    if(write) btn(tools,'Novo exame',()=>editExam(),true)
    const list=add(panel,'div','')
    search.oninput=()=>{
      current.bioSearch=search.value
      const query=search.value.trim().toLowerCase()
      list.replaceChildren()
      let line
      for(const e of exams) {
        const codes=codigos.filter(c=>c.exame===e.id && eligible(c,today)).map(c=>c.codigo+' · '+machineName(c.maquina)).join(', ')
        if(!(e.nome+' '+codes).toLowerCase().includes(query)) continue
        line ||= table(list,['Exame','Nome do exame na máquina','Unidade',...(write?['Ações']:[])])
        const cells=line([e.nome+(e.ativo?'':' · Inativo'),codes||'Sem vínculo',e.medida,...(write?['']:[])])
        if(write) {
          const group=add(cells[3],'div','','hx-group')
          if(e.ativo) btn(group,'Editar código',()=>editExam(e))
          btn(group,e.ativo?'Inativar':'Ativar',async()=>{
            await api(cqPath('situacao-exame'),{id:e.id,revisao:e.revisao,ativo:!e.ativo})
            await cqLoad()
          })
        }
      }
      if(!line) add(list,'p',query?'Nenhum exame encontrado.':'Nenhum exame cadastrado.','hx-panel')
    }
    search.oninput()
  }

  function ended(item) { return item.fim && item.fim<today }

  function showReferences(panel) {
    const active=materiais.filter(m=>!ended(m))
    const tools=add(panel,'div','','hx-row')
    add(tools,'strong',active.length===1?'1 material':active.length+' materiais')
    if(write) btn(tools,'Novo material',newMaterial,true)
    for(const m of active) {
      const box=add(panel,'section','','hx-panel cqb-material')
      const header=add(box,'div','','hx-row')
      const head=add(header,'div','')
      add(head,'strong',m.nome+' · '+m.lote)
      if(m.validade<today) add(head,'span','Validade do produto encerrada','hx-tag').dataset.state='warning'
      add(head,'small',[m.fabricante,m.equipamento,m.canal?'PRO IN '+m.canal:'Manual','Validade '+date(m.validade).slice(3),m.fim?'Válido até '+date(m.fim):''].filter(Boolean).join(' · '))
      if(write && !m.fim) btn(header,'Adicionar exame',()=>version(m))
      const refs=bio.filter(r=>r.materialId===m.id && !ended(r))
      if(!refs.length){
        add(box,'p','Nenhuma referência cadastrada para este material.')
        continue
      }
      const edit=write && !m.fim
      const line=table(box,['Exame','Média','DP','Vigência',...(edit?['Ações']:[])])
      for(const r of refs){
        const cells=line([r.nome+' · '+r.medida,num(r.alvo),num(r.dp),period(r),...(edit?['']:[])])
        if(edit) btn(cells[4],'Alterar parâmetros',()=>version(m,r))
      }
    }
    if(!active.length) add(panel,'p','Nenhum material em uso.','hx-panel')
  }

  function showHistory(panel) {
    const byMaterial=new Map(materiais.map(m=>[m.id,m]))
    const past=bio.filter(r=>!r.materialId || ended(r) || ended(byMaterial.get(r.materialId)||{}))
    const lots=materiais.filter(ended)
    const codes=codigos.filter(c=>!eligible(c,today))
    if(past.length){
      add(panel,'strong','Referências anteriores')
      const line=table(panel,['Exame','Material e lote','Parâmetros','Vigência'])
      for(const r of past){
        const m=byMaterial.get(r.materialId)
        line([[r.nome,r.medida].filter(Boolean).join(' · '),
          [m?.nome||r.nivel,m?.lote||r.lote,r.equipamento].filter(Boolean).join(' · ')||'—',cqParam(r)||'—',period(r)])
      }
    }
    if(lots.length){
      add(panel,'strong','Materiais encerrados')
      const line=table(panel,['Material e lote','Fabricante','Equipamento','Vigência'])
      for(const m of lots) line([m.nome+' · '+m.lote,m.fabricante,[m.equipamento,m.canal?'PRO IN '+m.canal:'Manual'].filter(Boolean).join(' · '),period(m)])
    }
    if(codes.length){
      add(panel,'strong','Códigos anteriores e programados')
      const line=table(panel,['Exame','Nome do exame na máquina','Equipamento','Vigência'])
      for(const c of codes) line([exams.find(e=>e.id===c.exame)?.nome||'—',c.codigo,machineName(c.maquina),period(c)])
    }
    if(!panel.childElementCount) add(panel,'p','Nenhum histórico disponível.','hx-panel')
  }

  function measure(ref,day,origin) {
    const fields=form(origin?'Nova dosagem':'Nova medição','registros',({referencia,...linha})=>({
      referencia,linhas:[{...linha,rodada:'CQ-'+crypto.randomUUID(),origemCaso:origin?.id}]
    }))
    const when=input(fields,'data','Data da medição','date',day)
    when.max=today
    const pick=select(fields,'referencia','Referência',[])
    const info=add(fields,'p','','cqb-wide')
    input(fields,'valor','Valor medido','number')
    const cv=input(fields,'cvLimite','CV limite (%)','number')
    cv.min='0'
    const reason=input(fields,'repeticao','Já existe medição · justifique a nova dosagem','text','',false,240)
    input(fields,'nota','Observações (opcional)','text','',false,240)
    let version=0
    pick.onchange=async()=>{
      const seq=++version,r=byRef.get(pick.value)
      cv.value=''
      reason.required=false
      reason.parentElement.hidden=true
      info.textContent=''
      if(!r) return
      info.textContent=r.lote+' · '+r.medida+' · Média '+num(r.alvo)+' · DP '+num(r.dp)
      try {
        const data=await api(cqPath('historico')+'&area=bioquimica&fim='+when.value)
        if(seq!==version) return
        const last=data.filter(x=>{
          const a=byRef.get(x.referencia)
          return a && (a.id===r.id || r.materialId && a.materialId===r.materialId && a.exameId===r.exameId)
        }).sort((a,b)=>b.atual.data.localeCompare(a.atual.data)||b.atual.instante.localeCompare(a.atual.instante))[0]?.atual
        if(!cv.value) cv.value=last?.cvLimite??''
        reason.required=last?.data===when.value
        reason.parentElement.hidden=!reason.required
      } catch(e){info.textContent=e.message}
    }
    when.onchange=()=>{
      const selected=pick.value || ref?.id
      pick.replaceChildren(new Option('Selecione',''))
      for(const r of bio.filter(r=>r.ativo && r.modo==='desvio' && eligible(r,when.value) && (!origin || r.id===ref.id)))
        pick.add(new Option(identity(r)+' · '+r.lote,r.id))
      pick.value=selected||''
      pick.onchange()
    }
    when.onchange()
  }

  function absence(r,day) {
    const others=lines.filter(x=>x.day===day && x.status==='Pendente' && r.materialId && x.r.materialId===r.materialId && r.id!==x.r.id)
    const fields=form('Não realizado · '+identity(r),'ausencias',x=>{
      const selected=x.todos?[r,...others.map(x=>x.r)]:[r]
      return selected.map(ref=>({descricao:x.descricao,data:day,referencia:ref.id,tipo:'Não realizado'}))
    })
    input(fields,'descricao','Justificativa (opcional)','text','',false,500)
    if(others.length) {
      const label=add(fields,'label','Incluir também os exames pendentes deste material · '+others.map(x=>x.r.nome).join(', '),'cqb-wide')
      const checkbox=add(label,'input','')
      checkbox.type='checkbox'
      checkbox.name='todos'
      label.prepend(checkbox)
    }
  }
  const rules={
    '1-2s':'Um ponto ultrapassou 2 DP.',
    '1-3s':'Um ponto ultrapassou 3 DP.',
    '2-2s':'Dois pontos consecutivos ultrapassaram 2 DP do mesmo lado.',
    'R-4s':'A diferença entre os pontos avaliados ultrapassou 4 DP.',
    '4-1s':'Quatro pontos consecutivos ultrapassaram 1 DP do mesmo lado.',
    '10x':'Dez pontos consecutivos ficaram do mesmo lado da média.'
  }
  async function details(r,h) {
    const a=h.atual
    const series=await api(cqPath('registros')+'&referencia='+r.id)
    const row=series.resultados.find(x=>x.atual.id===a.id)
    if(!row || row.atual.revisao!==a.revisao) throw new Error('Resultado atualizado. Recarregue a rotina.')
    if(current!==cqState || request!==cqRequest) return
    const d=dialog(identity(r))
    add(d,'p',date(a.data)+' · '+r.lote+' · '+num(a.valor)+' '+r.medida+' · CV limite '+num(a.cvLimite)+'%')
    for(const s of row.sinais) add(d,'strong',s+' · '+(rules[s]||s))
    if(row.sinais.length){
      const count=Math.max(...row.sinais.map(s=>({'2-2s':2,'R-4s':2,'4-1s':4,'10x':10}[s]||1)))
      const end=series.resultados.indexOf(row)+1
      add(d,'p','Pontos da série atual · '+series.resultados.slice(Math.max(0,end-count),end).map(x=>date(x.atual.data)+' ('+num(x.z)+' DP)').join(' · '))
      add(d,'small','Para investigar, confira a identificação do material, o lote, os parâmetros cadastrados e os registros do equipamento.')
    }
    add(d,'h3','Histórico')
    for(const v of row.historico) add(d,'p',(v.sinaisGravados?v.sinaisGravados+' · ':'')+v.autor+' · '+cqTime(v.instante)+' · '+num(v.valor)+' · CV limite '+num(v.cvLimite)+'% '+[v.motivo,v.repeticao,v.nota].filter(Boolean).join(' · '))
    for(const x of series.resultados.filter(x=>x.atual.origemCaso===a.id)) add(d,'p','Nova dosagem · '+date(x.atual.data)+' · '+num(x.atual.valor))
    for(const x of acoes.filter(x=>x.leitura===a.id || !x.leitura && x.data===a.data && x.referencia===r.id)) add(d,'p',x.tipo+' · '+x.autor+' · '+cqTime(x.instante)+' · '+x.descricao)
    const actions=add(d,'div','','hx-group')
    if(write){
      btn(actions,'Nova dosagem',()=>{d.close(); measure(r,today,a)})
      if(row.sinais.length || acoes.some(x=>x.leitura===a.id)) btn(actions,'Registrar ação',()=>{
        d.close()
        const fields=form('Acompanhar ocorrência','acoes-dia',x=>({...x,referencia:r.id,data:a.data,leitura:a.id,revisao:a.revisao}))
        select(fields,'tipo','Etapa',['Investigação','Ação corretiva','Conclusão'].map(x=>[x,x]))
        input(fields,'descricao','Descrição','text','',true,500)
      })
    }
    if(a.grupo) btn(actions,'Ver rodada',()=>{d.close();return cqOpenGroup(a.grupo)})
    if(write && row.pendente) btn(actions,'Pós-calibração',()=>{d.close();current.ref=r;cqEdit('post',row)})
    if(cqCan('corrigir')) btn(actions,'Corrigir',()=>{
      d.close()
      const fields=form('Corrigir medição','revisoes',x=>({...x,referencia:r.id,id:a.id,revisao:a.revisao,nota:a.nota}))
      input(fields,'valor','Valor medido','number',a.valor)
      input(fields,'cvLimite','CV limite (%)','number',a.cvLimite).min='0'
      input(fields,'motivo','Motivo','text','',true,240)
    })
    if(cqCan('anular') && !a.grupo) btn(actions,'Anular',()=>{
      d.close()
      const fields=form('Anular medição','anulacoes',x=>({...x,referencia:r.id,id:a.id,revisao:a.revisao,confirmar:true}))
      input(fields,'motivo','Motivo da anulação','text','',true,240)
    })
  }

  function graph(r) {
    const d=dialog('Levey–Jennings · '+r.nome)
    const filters=add(d,'div','','hx-group')
    const start=input(filters,'inicio','De','date',new Date(Date.parse(from.value)-29*86400000).toISOString().slice(0,10))
    const end=input(filters,'fim','Até','date',to.value)
    const mode=select(filters,'modo','Visualização',[['individual','Individual'],['comparar','Comparar materiais']],'','individual')
    mode.options[0].remove()
    const panel=add(d,'div','')
    let seq=0
    async function render() {
      const token=++seq
      panel.textContent='Carregando…'
      if(!start.value || !end.value || start.value>end.value) {panel.textContent='Confira o período.';return}
      const compare=mode.value==='comparar'
      const sources=bio.filter(x=>x.exameId===r.exameId && x.modo==='desvio' &&
        (compare || x.id===r.id || r.materialId && x.materialId===r.materialId))
      const history=await api(cqPath('historico')+'&area=bioquimica&inicio='+start.value+'&fim='+end.value)
      if(token!==seq) return
      panel.replaceChildren()
      const series=sources.map(ref=>({ref,points:history.filter(h=>h.referencia===ref.id)
        .sort((a,b)=>a.atual.data.localeCompare(b.atual.data)||a.atual.instante.localeCompare(b.atual.instante))})).filter(s=>s.points.length)
      if(!series.length) {panel.textContent='Sem medições no período.';return}
      const svg=(parent,name,attrs)=>{
        const el=document.createElementNS('http://www.w3.org/2000/svg',name)
        for(const [k,v] of Object.entries(attrs)) el.setAttribute(k,v)
        parent.append(el)
        return el
      }
      const colors=['accent','blue','green','violet','warning','danger']
      const fmt=n=>n==null?'—':n.toLocaleString('pt-BR',{maximumFractionDigits:3})
      const wrap=add(panel,'div','','cq-chart')
      const chart=svg(wrap,'svg',{viewBox:'0 0 760 280',role:'img','aria-label':'Resultados por data. Valores detalhados na tabela abaixo.'})
      const day=t=>Date.parse(t)/86400000
      const x=t=>start.value===end.value?400:80+(day(t)-day(start.value))*645/Math.max(1,day(end.value)-day(start.value))
      const value=(ref,v)=>compare?(v-ref.alvo)/ref.dp:v
      const values=series.flatMap(({ref,points})=>[value(ref,ref.alvo-3*ref.dp),value(ref,ref.alvo+3*ref.dp),...points.map(p=>value(ref,p.atual.valor))])
      const lo=Math.min(...values),hi=Math.max(...values)
      const y=v=>232-(v-lo)*200/(hi-lo||1)
      for(let i=0;i<=4;i++){
        const t=new Date(Date.parse(start.value)+Math.round((day(end.value)-day(start.value))*i/4)*86400000).toISOString().slice(0,10)
        if(i && (start.value===end.value || day(end.value)-day(start.value)<4 && i<4)) continue
        svg(chart,'text',{x:x(t),y:263,'text-anchor':'middle'}).textContent=date(t).slice(0,5)
      }
      const legend=add(panel,'div','','hx-group cqb-legend')
      const line=table(panel,['Material · Lote','Data','Medição','CV limite','Sinais'])
      series.forEach(({ref,points},index)=>{
        const color='var(--hx-'+colors[index%colors.length]+')'
        const vs=points.map(p=>p.atual.valor)
        const mean=vs.reduce((a,b)=>a+b,0)/vs.length
        const dp=vs.length<2?null:Math.sqrt(vs.reduce((a,b)=>a+(b-mean)**2,0)/(vs.length-1))
        const label=ref.nivel+' · '+ref.lote
        const key=add(legend,'div','')
        add(key,'strong',label+' · '+date(ref.inicio)).style.color=color
        add(key,'small','Média '+fmt(mean)+' · DP '+fmt(dp)+' · CV '+(dp!=null && mean>0?fmt(dp/mean*100)+'%':'—'))
        if(!compare || index===0) for(let k=-3;k<=3;k++){
          const v=compare?k:ref.alvo+k*ref.dp
          const left=compare || start.value===end.value?80:x(ref.inicio>start.value?ref.inicio:start.value)
          const right=compare || start.value===end.value?725:x(ref.fim && ref.fim<end.value?ref.fim:end.value)
          svg(chart,'line',{x1:left===right?left-24:left,x2:right,y1:y(v),y2:y(v),stroke:k===0?'var(--hx-muted)':'var(--hx-line)','stroke-dasharray':k?'5 3':''})
          svg(chart,'text',{x:left-6,y:y(v)+4,'text-anchor':'end'}).textContent=compare?k+' DP':num(+v.toFixed(4))
        }
        let last
        const counts=new Map(), indexByDay=new Map()
        for(const p of points) counts.set(p.atual.data,(counts.get(p.atual.data)||0)+1)
        for(const p of points) {
          const a=p.atual,n=counts.get(a.data),i=indexByDay.get(a.data)||0
          indexByDay.set(a.data,i+1)
          const shift=(i-(n-1)/2)*Math.min(10,40/n)
          const cx=x(a.data)+shift,cy=y(value(ref,a.valor))
          if(last && day(a.data)-day(last.data)<=1) svg(chart,'line',{x1:last.cx,x2:cx,y1:last.cy,y2:cy,stroke:color,'stroke-width':2})
          const dot=svg(chart,'circle',{cx,cy,r:4,fill:p.sinais.length?'var(--hx-danger)':color})
          svg(dot,'title',{}).textContent=label+' · '+date(a.data)+' · '+num(a.valor)
          line([label,date(a.data),num(a.valor)+' '+ref.medida,num(a.cvLimite)+'%',p.sinais.join(', ')||'—'])
          last={data:a.data,cx,cy}
        }
      })
    }
    for(const el of [start,end,mode]) el.onchange=()=>render().catch(e=>panel.textContent=e.message)
    return render()
  }

  const tools=add(root,'div','','hx-group cqb-tools')
  add(summary,'strong',from.value===today && to.value===today?'Controles de hoje':'Medições do período')
  if(write) btn(tools,'Nova medição',()=>measure(null,today),true)
  btn(tools,'Hoje',()=>{from.value=to.value=today;return cqLoad()})
  const more=select(tools,'mais','Outras consultas',[['serie','Séries e arquivos CSV'],['area','Histórico da área'],['pdf','Relatórios'],['deriva','Análise de deriva'],['importacoes','Importações'],['documentos','Revisões documentais']],'Abrir…')
  more.onchange=()=>{if(more.value) cqSwitch(more.value)}
  const filters=add(root,'div','','cqb-filters')
  const state=current.bioFilters??={}
  const search=input(filters,'exame','Exame ou código','search',state.search||'',false)
  const mat=select(filters,'material','Material',materiais.map(m=>[m.id,m.nome+' · '+m.lote]),'Todos',state.mat)
  const status=select(filters,'status','Situação',['Pendente','Não realizado','Realizado','Alerta','Violação'].map(k=>[k,k]),'Todas',state.status)
  const content=add(root,'div','')
  const lines=[]
  const key=(id,d)=>{const r=byRef.get(id);return (r?.materialId?r.materialId+'|'+r.exameId:id)+'|'+d}
  const visited=new Set()
  for(const h of rows){
    const r=byRef.get(h.referencia),a=h.atual
    visited.add(key(r.id,a.data))
    lines.push({r,day:a.data,h,status:!h.sinais.length?'Realizado':h.sinais.join()==='1-2s'?'Alerta':'Violação'})
  }
  for(let t=Date.parse(to.value);t>=Date.parse(from.value);t-=86400000){
    const day=new Date(t).toISOString().slice(0,10)
    for(const r of bio) {
      if(!r.ativo || r.modo!=='desvio' || !eligible(r,day) || visited.has(key(r.id,day))) continue
      const event=acoes.find(x=>x.referencia===r.id && x.data===day && x.tipo==='Não realizado')
      lines.push({r,day,event,status:event?'Não realizado':'Pendente'})
    }
  }
  lines.sort((a,b)=>b.day.localeCompare(a.day)||identity(a.r).localeCompare(identity(b.r),'pt-BR'))
  const counter=add(summary,'small','')
  let visible=[]
  btn(tools,'Exportar CSV',()=>cqDownload([['Data','Exame','Material','Lote','Média','DP','Resultado','Unidade','CV limite (%)','Situação','Motivo'],
    ...visible.map(({r,day,h,status,event})=>[day,r.nome,r.nivel,r.lote,r.alvo,r.dp,h?.atual.valor,r.medida,h?.atual.cvLimite,status,event?.descricao||h?.atual.repeticao])],'medicoes.csv'))
  function show() {
    Object.assign(state,{search:search.value,mat:mat.value,status:status.value})
    content.replaceChildren()
    visible=lines.filter(x=>(!state.mat||state.mat===x.r.materialId) && (!state.status||state.status===x.status) &&
      [x.r.nome,...codigos.filter(c=>c.exame===x.r.exameId).map(c=>c.codigo)].join(' ').toLowerCase().includes(state.search.trim().toLowerCase()))
    const pending=visible.filter(x=>x.status==='Pendente').length
    counter.textContent=visible.length+(visible.length===1?' registro · ':' registros · ')+pending+(pending===1?' pendente':' pendentes')
    if(!visible.length){
      const box=add(content,'section','','hx-panel')
      add(box,'h3',bio.length?'Nenhum controle neste filtro':'Cadastre seu primeiro material')
      add(box,'p',bio.length?'Confira a data, a vigência e os filtros.':'Associe os exames e defina a média e o desvio padrão de cada referência.')
      btn(box,'Materiais e referências',()=>cqSwitch('referencias'))
      return
    }
    const line=table(content,['Exame e material','Média ± DP','Medição','CV limite','Situação','Ações'])
    const pageSize=100
    const pages=Math.ceil(visible.length/pageSize)
    let page=0
    function draw(){
      const start=page*pageSize
      content.querySelector('tbody').replaceChildren()
      for(const {r,day,h,status,event} of visible.slice(start,start+pageSize)){
        const a=h?.atual
        const cells=line(['',num(r.alvo)+' ± '+num(r.dp),a?num(a.valor)+' '+r.medida:'—',a?.cvLimite!=null?num(a.cvLimite)+'%':'—','',''])
        add(cells[0],'strong',identity(r))
        add(cells[0],'small',date(day)+' · '+r.lote)
        add(cells[4],'span',status,'hx-tag').dataset.state=({Realizado:'success',Alerta:'warning',Violação:'error'})[status]||''
        if(event?.descricao) add(cells[4],'small',event.descricao)
        const last=a && acoes.filter(x=>x.leitura===a.id).at(-1)
        if(last) add(cells[4],'small',last.tipo)
        const group=add(cells[5],'div','','hx-group')
        if(h) btn(group,h.sinais.length?'Ver regra':'Histórico',()=>details(r,h))
        else if(write && day<=today){
          btn(group,'Registrar',()=>measure(r,day))
          if(!event) btn(group,'Não realizado',()=>absence(r,day))
        }
        btn(group,'Gráfico',()=>graph(r))
      }
      if(pages>1){
        nav.replaceChildren()
        btn(nav,'Anterior',()=>{page--;draw()}).disabled=page===0
        add(nav,'small','Página '+(page+1)+' de '+pages)
        btn(nav,'Próxima',()=>{page++;draw()}).disabled=page===pages-1
      }
    }
    const nav=add(content,'div','','hx-group')
    draw()
  }
  search.oninput=mat.onchange=status.onchange=show
  show()
}
