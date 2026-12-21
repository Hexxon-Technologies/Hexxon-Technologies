'use strict'

// Componentes comuns ao painel administrativo e à área da equipe.
const centrais=(()=>{
  const sources={
    ia_painel:'Resumo do painel',ia_auditoria:'Resumo da auditoria',
    ia_lote:'Prévia de lote de CQ',ia_deriva:'Deriva de CQ',ia_prioridades:'Prioridades',
    ia_chat:'Chat do Labs',ia_voz:'Voz',ia_causas:'Investigação de CQ',ia_cq:'Assistência de CQ',ia_visor:'Leitura do visor',organizacao:'Organização',medicoes:'Medições de CQ',referencias:'Referências',
    pendencias:'Pendências de CQ',importacoes:'Importações de CQ',qualidade:'Revisões documentais',
    hematologia:'Hematologia',sedimento:'Sedimento',documentos:'Relatórios de CQ',
    relatorios:'Relatórios V2',recepcao:'Recepção e WhatsApp',estoque_legado:'Estoque do LabBio',reagentes:'Reagentes',equipamentos:'Equipamentos',temperatura:'Temperatura'
  }
  const actions={criar:'Cadastro',registrar:'Registro',revisar:'Revisão',editar:'Edição',anular:'Anulação',
    incorporar:'Medição incorporada',arquivar:'Pendência arquivada',emitir:'Emissão',assinar:'Assinatura',
    cancelar:'Cancelamento',classificar:'Classificação',importar:'Importação',entrada:'Entrada',saida:'Saída',
    agendar:'Agendamento',encerrar:'Encerramento',reabrir:'Reabertura'}
  const reasons={SEM_REFERENCIA:'Sem referência',REFERENCIA_AUSENTE:'Referência ausente',
    VALOR_AUSENTE:'Sem valor',DATA_AUSENTE:'Sem data'}
  const when=t=>new Date(t).toLocaleString('pt-BR',{timeZone:'America/Sao_Paulo'})
  const date=d=>d?d.split('-').reverse().join('/'):'Sem data'
  const value=v=>v==null?'Não informado':String(v).replace('.',',')
  function add(parent,tag,text='',cls='') {
    const el=document.createElement(tag)
    el.className=cls
    el.textContent=text
    parent.append(el)
    return el
  }
  function button(parent,label,fn,variant='') {
    const b=add(parent,'button',label,'hx-btn '+variant)
    b.type='button'
    b.onclick=fn
    return b
  }
  function field(parent,label,name,type='select',options={}) {
    const wrap=add(parent,'label',label,'hx-field')
    const el=add(wrap,type==='select'?'select':'input')
    el.name=name
    if (type==='select') {
      for (const [id,text] of Object.entries(options)) el.add(new Option(text,id))
    } else el.type=type
    return el
  }
  function badge(parent,label,state='') {
    add(parent,'span',label,'hx-tag').dataset.state=state
  }
  function pair(dl,k,v) {
    const row=add(dl,'div')
    add(row,'dt',k)
    add(row,'dd',v??'Não informado')
  }
  function section(host,title,subtitle) {
    const root=add(host,'section','','hx-panel hx-central')
    add(root,'h2',title)
    add(root,'p',subtitle)
    return root
  }
  function status(root) {
    const p=add(root,'p','','central-status')
    p.setAttribute('role','status')
    return p
  }
  function auditoria(host,path,modules) {
    const root=section(host,'Histórico de eventos','Consulte os registros da equipe por unidade, origem e período. Horários de Brasília.')
    const form=add(root,'form','','central-filters')
    const unit=field(form,'Unidade','unidade')
    const source=field(form,'Origem','fonte','select',{'':'Todas as origens'})
    field(form,'De','inicio','date')
    field(form,'Até','fim','date')
    const search=field(form,'Pesquisar','busca','search')
    search.maxLength=100
    search.placeholder='Autor, ação ou identificador'
    const tools=add(form,'div','','hx-group')
    button(tools,'Limpar',()=>{form.reset();apply()},'plain')
    add(tools,'button','Filtrar','hx-btn primary').type='submit'
    let resumoBox=null
    if (modules && typeof apiStream==='function' && typeof labsPath==='function') {
      resumoBox=add(root,'div','','ia-auditoria-box')
      const bar=add(resumoBox,'div','','hx-group ia-filtros')
      const dias=field(bar,'Resumo da auditoria','dias','select',{7:'Últimos 7 dias',14:'Últimos 14 dias',30:'Últimos 30 dias'})
      const resumir=button(bar,'Resumir eventos',gerarResumo,'')
      const pararResumo=button(bar,'Interromper',()=>abortResumo?.abort(),'plain')
      pararResumo.hidden=true
      const rStatus=status(resumoBox)
      const rOut=add(resumoBox,'div','','ia-lista')
      let abortResumo=null,rReq=0
      async function gerarResumo() {
        abortResumo?.abort()
        const n=++rReq
        const ativo=()=>resumoBox.isConnected && n===rReq
        const ac=new AbortController()
        abortResumo=ac
        resumir.disabled=dias.disabled=true
        pararResumo.hidden=false
        rOut.replaceChildren()
        rStatus.textContent='Consolidando eventos de auditoria…'
        let titulo=null,textoEl=null,fontesMeta=[]
        try {
          const done=await apiStream(labsPath()+'assistente/resumo-auditoria/stream',{
            unidade:unit.value||null,fonte:source.value||null,dias:Number(dias.value)
          },{
            onMeta(meta) {
              if (!ativo()) return
              fontesMeta=meta.fontes||[]
              rStatus.textContent=date(meta.inicio)+' a '+date(meta.fim)+' · '+meta.escopo
              if (meta.indicadores?.length) {
                const contagens=add(rOut,'div','','ia-contagens')
                for (const m of meta.indicadores) {
                  const box=add(contagens,'div','')
                  add(box,'strong',String(m.valor))
                  add(box,'small',m.rotulo)
                }
              }
              const bloco=add(rOut,'div','','ia-resumo-texto')
              titulo=add(bloco,'strong','Resumo da auditoria · gerando…')
              textoEl=add(bloco,'p','')
            },
            onDelta(chunk) {
              if (ativo() && textoEl) textoEl.textContent+=chunk
            }
          },ac.signal)
          if (!ativo() || !done) return
          if (titulo) titulo.textContent=done.gerada?'Resumo da auditoria · IA':'Resumo estruturado · sem geração'
          if (textoEl) textoEl.textContent=done.texto
          const det=add(rOut,'details','','hx-review')
          add(det,'summary','Conferir dados usados')
          for (const linha of (done.fontes||fontesMeta)) add(det,'p',linha)
        } catch(e) {
          if (!ativo()) return
          if (e.name==='AbortError') {
            rStatus.textContent='Resumo interrompido.'
            if (titulo) titulo.textContent='Resumo interrompido'
          } else rStatus.textContent=e.message
        } finally {
          if (abortResumo===ac) abortResumo=null
          if (ativo()) {
            pararResumo.hidden=true
            resumir.disabled=dias.disabled=false
          }
        }
      }
    }
    const notice=status(root)
    const rows=add(root,'div','','central-list')
    const pager=add(root,'div','','split central-pager')
    const prev=button(pager,'Anterior',()=>load(page-1))
    const index=add(pager,'span')
    const next=button(pager,'Próxima',()=>load(page+1))
    let request=0,page=0,query
    form.onsubmit=e=>{e.preventDefault();apply()}
    function apply() {
      query=new URLSearchParams([...new FormData(form)].filter(([,v])=>v!==''))
      load(0)
    }
    async function load(n) {
      const token=++request
      rows.replaceChildren()
      pager.hidden=true
      notice.textContent='Consultando eventos…'
      query.set('pagina',n)
      try {
        const data=await api(path+'?'+query)
        if (!root.isConnected || token!==request) return
        if (!unit.length) {
          unit.add(new Option(data.organizacao?'Toda a organização':'Unidades permitidas',''))
          for (const u of data.unidades) unit.add(new Option(u.nome,u.id))
          if (!data.organizacao && data.unidades.length===1) {
            unit.options[0].text=data.unidades[0].nome
            unit.disabled=true
          }
          for (const [id,label] of Object.entries(sources)) {
            if (id==='organizacao' && !data.organizacao) continue
            const module=({ia_visor:'manutencao_temperaturas',recepcao:'recepcao_resultados',estoque_legado:'estoque_reagentes',reagentes:'estoque_reagentes',temperatura:'manutencao_temperaturas',
              equipamentos:'manutencao_temperaturas'})[id] || 'controle_qualidade'
            if (modules && !['organizacao','relatorios','ia_chat','ia_voz','ia_prioridades','ia_painel','ia_auditoria'].includes(id) && !modules.includes(module)) continue
            source.add(new Option(label,id))
          }
        }
        page=n
        notice.textContent=data.eventos.length?'':'Nenhum evento encontrado. Confira os filtros.'
        for (const item of data.eventos) {
          const row=add(rows,'details','','central-event')
          const head=add(row,'summary')
          const title=add(head,'span')
          add(title,'strong',actions[item.acao] || item.acao.replaceAll('_',' '))
          add(title,'small',item.autor)
          badge(head,sources[item.fonte] || item.fonte)
          const time=add(head,'span',when(item.instante))
          add(time,'small',item.unidade || 'Organização')
          const dl=add(row,'dl')
          pair(dl,'Identificador',item.objeto)
          if (item.revisao!=null) pair(dl,'Revisão',item.revisao)
          pair(dl,'Ação registrada',item.acao)
          if (modules && item.fonte==='pendencias') {
            button(dl,'Ver revisão de CQ',()=>goLab('pendencias',{origem:item.objeto,unidade:item.unidadeId}),'plain')
          }
        }
        pager.hidden=!data.mais && !n
        index.textContent='Página '+(n+1)
        prev.disabled=!n
        next.disabled=!data.mais
        if (n) form.scrollIntoView({block:'start'})
      } catch(e) {
        if (token===request) notice.textContent=e.message
      }
    }
    apply()
  }

  function pendencias(host,canReview,options) {
    const path=labsPath()+'cq/pendencias'
    const root=section(host,'Conferência de medições','Registros importados do LabBio que precisam de revisão antes de entrar nas séries de controle.')
    const filters=add(root,'div','','central-filters cq-filters')
    const unit=field(filters,'Unidade','unidade')
    const search=field(filters,'Pesquisar','busca','search')
    search.placeholder='Exame, lote ou identificador'
    const filter=field(filters,'Situação','situacao','select',{pendente:'Pendentes',incorporar:'Incorporadas',arquivar:'Arquivadas',todas:'Todas'})
    button(filters,'Atualizar',()=>load(unit.value))
    const notice=status(root)
    const counts=add(root,'div','','central-counts')
    const rows=add(root,'div','','central-list')
    let request=0,entries=[]
    unit.onchange=()=>load(unit.value)
    filter.onchange=search.oninput=render
    function render() {
      rows.replaceChildren()
      const term=search.value.trim().toLocaleLowerCase('pt-BR')
      for (const record of entries) {
        const i=record.item
        if (filter.value!=='todas' && filter.value!==(i.acao || 'pendente')) continue
        if (![i.exame,i.lote,i.origemId].join(' ').toLocaleLowerCase('pt-BR').includes(term)) continue
        const row=add(rows,'article','','central-review')
        const title=add(row,'div')
        add(title,'strong',i.exame || 'Exame não identificado')
        add(title,'small',[i.area,i.nivel,i.lote].filter(Boolean).join(' · '))
        const detail=add(row,'div',date(i.data))
        add(detail,'small','Valor original · '+value(i.valor))
        badge(row,i.acao?actions[i.acao]:reasons[i.motivo],i.acao==='incorporar'?'success':i.acao?'':'warning')
        button(row,i.acao || !canReview?'Detalhes':'Revisar',()=>review(record))
      }
      if (!rows.children.length) add(rows,'p',entries.length?'Nenhuma medição para estes filtros.':'Nenhuma pendência importada nesta unidade.','central-empty')
    }
    async function load(id,message='') {
      const token=++request
      rows.replaceChildren()
      counts.replaceChildren()
      entries=[]
      notice.textContent='Carregando medições…'
      try {
        const data=await api(path+(id?'?unidade='+id:''))
        if (token!==request || !root.isConnected) return
        unit.replaceChildren(...data.unidades.map(u=>new Option(u.nome,u.id)))
        unit.value=data.unidade
        unit.disabled=data.unidades.length===1
        entries=data.registros
        for (const [key,label] of [['pendente','Pendentes'],['incorporar','Incorporadas'],['arquivar','Arquivadas']]) {
          const n=entries.filter(e=>(e.item.acao || 'pendente')===key).length
          const b=button(counts,label,()=>{filter.value=key;render()},'plain')
          b.prepend(Object.assign(document.createElement('strong'),{textContent:n}))
        }
        notice.textContent=message || (canReview?'':'Somente consulta. A revisão exige permissão para importar e registrar medições.')
        render()
      } catch(e) {
        if (token===request) notice.textContent=e.message
      }
    }
    function review({item:i,opcoes}) {
      const dialog=add(root,'dialog','','hx-dialog hx-drawer central-drawer')
      dialog.setAttribute('aria-labelledby','reviewTitle')
      dialog.onclose=()=>dialog.remove()
      const form=add(dialog,'form')
      const top=add(form,'div','','split')
      add(top,'h2',i.exame || 'Medição','').id='reviewTitle'
      button(top,'Fechar',()=>dialog.close(),'plain')
      add(form,'p',reasons[i.motivo]+' · '+unit.selectedOptions[0].text)
      const dl=add(form,'dl')
      pair(dl,'Origem no LabBio',i.origemId)
      pair(dl,'Data da medição',date(i.data))
      pair(dl,'Área e nível',[i.area,i.nivel].filter(Boolean).join(' · ') || '—')
      pair(dl,'Lote',i.lote)
      pair(dl,'Equipamento',i.equipamento)
      pair(dl,'Valor original',value(i.valor))
      pair(dl,'Alvo e desvio padrão',[i.alvo,i.dp].map(value).join(' · '))
      pair(dl,'Limite de CV (%)',value(i.limite))
      pair(dl,'Situação original',i.situacaoOriginal)
      pair(dl,'Corte da importação',when(i.corte))
      const describe=r=>[r.nome,r.medida,r.lote,r.nivel,r.equipamento,r.fabricante,
        r.modo==='desvio'?'Alvo '+value(r.alvo)+' · DP '+value(r.dp)+' · Limite de CV '+value(r.limite)+'%':
          'Intervalo '+value(r.minimo)+' a '+value(r.maximo),date(r.inicio)+' a '+date(r.fim)].filter(Boolean).join(' · ')
      if (i.acao) {
        pair(dl,'Decisão',actions[i.acao])
        pair(dl,'Responsável',i.autor)
        pair(dl,'Registrada em',when(i.instante))
        pair(dl,'Justificativa',i.justificativa)
        if (i.leituraId) {
          pair(dl,'Referência',opcoes.length?describe(opcoes[0]):i.referencia)
          pair(dl,'Medição no Hexxon',i.leituraId)
        }
      } else if (canReview) {
        const decision=field(form,'Decisão','acao','select',{'':'Selecione uma decisão'})
        decision.required=true
        if (opcoes.length) decision.add(new Option('Incorporar à série de CQ','incorporar'))
        decision.add(new Option('Arquivar sem incorporar','arquivar'))
        const ref=field(form,'Referência compatível','referencia','select',{'':'Selecione a referência'})
        for (const r of opcoes) ref.add(new Option(describe(r),r.id))
        const hint=add(form,'p')
        const reason=field(form,'Justificativa','justificativa','text')
        reason.maxLength=240
        reason.required=true
        const check=add(form,'label','','central-check')
        const confirm=add(check,'input')
        confirm.type='checkbox'
        confirm.required=true
        add(check,'span','Conferi a origem e confirmo esta decisão definitiva.')
        const error=add(form,'p')
        error.setAttribute('role','alert')
        const actionsBar=add(form,'div','','hx-actions')
        const save=add(actionsBar,'button','Confirmar decisão','hx-btn primary')
        save.type='submit'
        decision.onchange=()=>{
          ref.value=''
          confirm.checked=false
          ref.required=decision.value==='incorporar'
          ref.parentElement.hidden=!ref.required
          hint.textContent=ref.required?'O Hexxon avaliará a medição agora. A situação original ficará preservada na revisão.':
            decision.value?'O registro ficará no histórico, fora das séries de CQ.':
            opcoes.length?'Escolha a referência após conferir os dados.':'Sem referência compatível ou dados completos. Mantenha pendente para investigar ou arquive com justificativa.'
        }
        decision.onchange()
        ref.onchange=()=>{
          confirm.checked=false
          const r=opcoes.find(o=>o.id===ref.value)
          if (!r) hint.textContent='Selecione uma referência para conferir a vigência.'
          else hint.textContent=describe(r)+' · O Hexxon fará uma nova avaliação e preservará o histórico original.'
        }
        form.onsubmit=async event=>{
          event.preventDefault()
          if (save.disabled || !dialog.isConnected) return
          save.disabled=true
          error.textContent=''
          const id=unit.value
          try {
            const result=await api(path+'?unidade='+id,{origem:i.origemId,acao:decision.value,
              referencia:ref.required?ref.value:null,justificativa:reason.value.trim(),confirmar:confirm.checked})
            if (!root.isConnected || unit.value!==id) return
            dialog.close()
            await load(id,actions[result.acao]+'. Consulte a decisão pelo filtro de situação.')
          } catch(e) {
            error.textContent=e.message
            save.disabled=false
          }
        }
      }
      dialog.showModal()
    }
    if (options?.origem) {
      filter.value='todas'
      search.value=options.origem
    }
    load(options?.unidade)
  }
  return {auditoria,pendencias}
})()
