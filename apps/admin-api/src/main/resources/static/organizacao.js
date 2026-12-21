'use strict'

const orgModuleLabels = {
  controle_qualidade: ['Controle de qualidade', 'PRO IN, PRO EX, Westgard e Levey-Jennings.'],
  estoque_reagentes: ['Estoque e reagentes', 'Lotes, validades e movimentações de consumo.'],
  manutencao_temperaturas: ['Manutenção e temperaturas', 'Registros preventivos e monitoramento diário.'],
  integracao_cobas: ['Integração COBAS MIRA', 'Fila de conferência, retenção C01–C04 e TXT imutável.'],
  recepcao_resultados: ['Recepção de resultados', 'Conferência de lançamentos entre bancada e recepção.'],
  financeiro_ia: ['Financeiro e IA', 'Conciliação e apoio analítico futuro.']
}
const orgRoleLabels = {
  administrador: 'Administrador',
  tecnico: 'Técnico / Farmacêutico',
  recepcao: 'Recepção',
  financeiro: 'Financeiro'
}
const orgPermLabels = {
  gerir_equipe_unidades: 'Gerir equipe e unidades',
  configurar_marca_dominios: 'Configurar marca e domínios',
  conciliar_estoque: 'Conferir e incorporar lotes importados',
  operar_qualidade_estoque: 'Operar estoque, equipamentos e temperatura',
  consultar_cq: 'Consultar controle de qualidade',
  registrar_cq: 'Registrar medições, referências e documentos',
  corrigir_cq: 'Corrigir medições',
  importar_cq: 'Importar medições',
  anular_cq: 'Anular medições e rodadas de CQ',
  conferir_liberar_resultados: 'Conferir e liberar resultados',
  lancar_atendimento_recepcao: 'Lançar atendimentos na recepção',
  consultar_financeiro_faturamento: 'Consultar financeiro e faturamento'
}
const orgProductLabels = {
  labs: ['Hexxon Labs', 'Operação laboratorial e LIS'],
  clinic: ['Hexxon Clinic', 'Clínicas multiprofissionais'],
  fisio: ['Hexxon Fisio', 'Fisioterapia e reabilitação'],
  hospitals: ['Hexxon Hospitals', 'Gestão hospitalar e redes']
}
const orgInviteLabels = { pendente: 'Convite pendente', aceito: 'Convite aceito', revogado: 'Revogado' }

let orgData = null
let activeOrganizationId, orgRequest=0
let orgTab = 'cadastro'
let orgSaving = false
let orgDialogHandler = null

const orgDialog = byId('orgDialog')
const orgCanEdit = () => ['ADMIN', 'COMERCIAL'].includes(session?.conta?.perfil)

function orgResetMessages() {
  byId('orgError').textContent = ''
  byId('orgNotice').textContent = ''
}

function orgSetNotice(msg) {
  byId('orgError').textContent = ''
  byId('orgNotice').textContent = msg
}

function orgSetError(err) {
  byId('orgNotice').textContent = ''
  showError('orgError', err)
}

function orgField(parent, labelText, inputTag, attrs = {}, hint = '') {
  const label = text(parent, 'label', labelText)
  const el = document.createElement(inputTag)
  for (const [k, v] of Object.entries(attrs)) {
    if (v !== undefined && v !== null) el[k] = v
  }
  label.append(el)
  if (hint) text(label, 'small', hint)
  return el
}

function orgSelectOptions(select, options, selected) {
  for (const [value, label] of options) {
    const opt = new Option(label, value, false, value === selected)
    select.add(opt)
  }
}

function orgMakeBadge(parent, labelText, bgColor) {
  const hex = /^#[0-9a-fA-F]{6}$/.test(bgColor || '') ? bgColor : '#542f83'
  const initials = (labelText || 'HX').trim().slice(0, 3).toUpperCase()
  const badge = text(parent, 'span', initials, 'badge')
  badge.setAttribute('aria-hidden', 'true')
  badge.style.color = hex
  badge.style.backgroundColor = hex + '18'
  const lum = parseInt(hex.slice(1, 3), 16) + 2 * parseInt(hex.slice(3, 5), 16)
  if (lum > 420) {
    badge.style.color = '#202820'
    badge.style.backgroundColor = hex
    badge.style.border = '1px solid var(--line)'
  }
  return badge
}

async function openOrganization(id, tab = 'cadastro') {
  byId('office').hidden=true
  byId('orgBack').textContent='← '+(office.origin()||'Clientes')
  byId('accessError').textContent = ''
  for (const name of ['intel','customers', 'team', 'account']) byId(name).hidden = true
  byId('pageTitle').textContent=(office.origin()||'Clientes')+' / Organização'
  byId('organization').hidden = false
  byId('orgBack').focus({preventScroll:true})
  window.scrollTo(0,0)
  activeOrganizationId=id
  orgData=null
  for(const name of ['orgHero','orgRevision','orgIncome','orgStatus','orgPanel'])byId(name).replaceChildren()
  byId('orgReadOnly').hidden=true
  orgTab = tab
  orgResetMessages()
  await loadOrganization(id)
}

async function loadOrganization(id = activeOrganizationId) {
  if (!id || id!==activeOrganizationId) return
  const request=++orgRequest
  byId('orgReload').disabled = true
  byId('orgPanel').setAttribute('aria-busy','true')
  try {
    const data=await api('empresas/' + id)
    if(request!==orgRequest)return
    orgData=data
    renderOrganization()
  } catch (err) {
    if(request===orgRequest)orgSetError(err)
  } finally {
    if(request===orgRequest){
      byId('orgReload').disabled = false
      byId('orgPanel').setAttribute('aria-busy','false')
    }
  }
}

function renderOrganization() {
  if (!orgData) return
  const o = orgData
  const iv = o.identidadeVisual
  byId('orgRevision').textContent = `Revisão #${o.revisao}`
  const hero = byId('orgHero')
  hero.replaceChildren()
  orgMakeBadge(hero, iv.sigla || o.nome.slice(0, 2), iv.corPrimaria)
  const heading = text(hero, 'div', '')
  text(heading, 'h1', o.nome)
  const domText = iv.dominioPublico ? `${iv.dominioInterno} · ${iv.dominioPublico}` : iv.dominioInterno
  text(heading, 'small', `${names[o.tipo]} · ${domText}`)
  const status = byId('orgStatus')
  status.textContent = names[o.situacao] || o.situacao
  status.className = 'pill ' + o.situacao
  byId('orgIncome').textContent = money(o.mensalidadeVigenteCentavos) + '/mês'
  byId('orgReadOnly').hidden = orgCanEdit()

  for (const btn of document.querySelectorAll('[data-org-tab]')) {
    if (btn.dataset.orgTab === 'auditoria') btn.hidden = session?.conta?.perfil !== 'ADMIN'
    btn.setAttribute('aria-pressed', String(btn.dataset.orgTab === orgTab))
  }
  const panel = byId('orgPanel')
  panel.replaceChildren()
  const builders = {
    cadastro: renderOrgCadastro,
    identidade: renderOrgIdentidade,
    unidades: renderOrgUnidades,
    funcionarios: renderOrgFuncionarios,
    contratos: renderOrgContratos,
    auditoria: host => centrais.auditoria(host, 'empresas/' + o.id + '/auditoria'),
    permissoes: renderOrgPermissoes
  }
  ;(builders[orgTab] || renderOrgCadastro)(panel)
}

async function orgMutate(path, payload, message, method = 'PUT') {
  if (orgSaving || byId('orgReload').disabled) return false
  orgSaving = true
  const request=++orgRequest
  byId('orgReload').disabled=true
  try {
    const result = await api(`empresas/${orgData.id}${path}`, payload, method)
    if(request!==orgRequest)return false
    orgData=result
    renderOrganization()
    orgSetNotice(message)
    return true
  } catch (err) {
    if(request===orgRequest)orgSetError(err)
    return false
  } finally {
    if(request===orgRequest)byId('orgReload').disabled=false
    orgSaving = false
  }
}

function renderOrgCadastro(panel) {
  const o = orgData
  const editable = orgCanEdit()
  const card = text(panel, 'form', '', 'org-card')
  text(card, 'h2', 'Dados cadastrais')
  text(card, 'p', 'Alterações incrementam a revisão da organização para evitar sobrescrita entre abas.')
  const pair1 = text(card, 'div', '', 'pair')
  const nome = orgField(pair1, 'Nome de exibição', 'input', { value: o.nome, required: true, maxLength: 100, disabled: !editable })
  const tipo = orgField(pair1, 'Tipo de cliente', 'select', { disabled: !editable })
  orgSelectOptions(tipo, [['empresa', 'Empresa'], ['autonomo', 'Profissional autônomo']], o.tipo)
  const pair2 = text(card, 'div', '', 'pair')
  const doc = orgField(pair2, 'Documento fictício (CNPJ / CPF)', 'input', { value: o.documento || '', maxLength: 32, placeholder: 'Opcional', disabled: !editable })
  const email = orgField(pair2, 'E-mail de contato', 'input', { type: 'email', value: o.contatoEmail || '', maxLength: 254, placeholder: 'contato@exemplo.example', disabled: !editable })
  const obs = orgField(card, 'Observações internas', 'textarea', { value: o.observacoes || '', maxLength: 500, disabled: !editable })

  if (editable) {
    const actions = text(card, 'div', '', 'org-form-actions')
    const save = text(actions, 'button', 'Salvar cadastro', 'primary')
    save.type = 'submit'
  }
  card.onsubmit = async e => {
    e.preventDefault()
    await orgMutate('/cadastro', {
      revisao: Number(o.revisao),
      nome: nome.value.trim(),
      tipo: tipo.value,
      documento: doc.value.trim() || null,
      contatoEmail: email.value.trim() || null,
      observacoes: obs.value.trim()
    }, 'Cadastro atualizado.')
  }

  // ACC-03: Dados institucionais e destinatários de relatórios (Hexxon App Admin)
  const instCard = text(panel, 'section', '', 'org-card')
  text(instCard, 'h2', 'Dados institucionais e relatórios PDF')
  text(instCard, 'p', 'Carregando dados institucionais da organização…')
  const reqId = orgRequest
  api(`empresas/${o.id}/institucional`).then(inst => {
    if (reqId !== orgRequest || !instCard.isConnected) return
    renderOrgInstitucional(instCard, o.id, inst, editable)
  }).catch(err => {
    if (reqId !== orgRequest || !instCard.isConnected) return
    instCard.replaceChildren()
    text(instCard, 'h2', 'Dados institucionais e relatórios PDF')
    text(instCard, 'p', err?.message || 'Não foi possível carregar os dados institucionais.')
  })
}

function renderOrgInstitucional(host, orgId, inst, editable) {
  const dests = (inst.destinatarios || []).map(x => ({ ...x }))
  host.replaceChildren()
  const form = text(host, 'form', '')
  text(form, 'h2', 'Dados institucionais e relatórios PDF')
  text(form, 'p', 'CNES, CNPJ, Responsável Técnico e rodapé aplicados automaticamente aos relatórios PDF da organização.')
  const p1 = text(form, 'div', '', 'pair')
  const razao = orgField(p1, 'Razão social', 'input', { value: inst.razaoSocial || '', maxLength: 200, disabled: !editable })
  const cnpj = orgField(p1, 'CNPJ', 'input', { value: inst.cnpj || '', maxLength: 30, disabled: !editable })
  const p2 = text(form, 'div', '', 'pair')
  const cnes = orgField(p2, 'CNES', 'input', { value: inst.cnes || '', maxLength: 30, disabled: !editable })
  const rt = orgField(p2, 'Responsável Técnico', 'input', { value: inst.responsavelTecnico || '', maxLength: 160, disabled: !editable })
  const p3 = text(form, 'div', '', 'pair')
  const cons = orgField(p3, 'Conselho / Registro', 'input', { value: inst.registroConselho || '', maxLength: 60, placeholder: 'CRF / CRBM / CRM', disabled: !editable })
  const tel = orgField(p3, 'Telefone', 'input', { value: inst.telefone || '', maxLength: 50, disabled: !editable })
  const p4 = text(form, 'div', '', 'pair')
  const end = orgField(p4, 'Endereço', 'input', { value: inst.endereco || '', maxLength: 300, disabled: !editable })
  const cid = orgField(p4, 'Cidade / UF', 'input', { value: inst.cidadeUf || '', maxLength: 120, disabled: !editable })
  const p5 = text(form, 'div', '', 'pair')
  const em = orgField(p5, 'E-mail institucional', 'input', { type: 'email', value: inst.email || '', maxLength: 200, disabled: !editable })
  const rod = orgField(p5, 'Rodapé dos relatórios PDF', 'input', { value: inst.rodapeDocumentos || '', maxLength: 300, disabled: !editable })

  const destBox = text(form, 'div', '')
  text(destBox, 'h3', 'Destinatários de relatórios')
  const destList = text(destBox, 'div', '')
  function drawDests() {
    destList.replaceChildren()
    if (!dests.length) {
      text(destList, 'small', 'Nenhum destinatário cadastrado.')
      return
    }
    dests.forEach((d, idx) => {
      const row = text(destList, 'div', '', 'split')
      text(row, 'span', [d.nome, d.email, d.cargo].filter(Boolean).join(' · '))
      if (editable) {
        const rm = text(row, 'button', 'Remover')
        rm.type = 'button'
        rm.onclick = () => { dests.splice(idx, 1); drawDests() }
      }
    })
  }
  drawDests()

  if (editable) {
    const addPair = text(destBox, 'div', '', 'pair')
    const dn = orgField(addPair, 'Nome do destinatário', 'input', { maxLength: 120 })
    const de = orgField(addPair, 'E-mail do destinatário', 'input', { type: 'email', maxLength: 200 })
    const addBtn = text(destBox, 'button', '+ Adicionar destinatário')
    addBtn.type = 'button'
    addBtn.onclick = () => {
      const val = de.value.trim().toLowerCase()
      if (!val || !/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(val)) {
        orgSetError({ message: 'Informe um e-mail válido para o destinatário.' })
        return
      }
      if (dests.some(x => x.email.toLowerCase() === val)) {
        orgSetError({ message: 'Destinatário já cadastrado.' })
        return
      }
      dests.push({ nome: dn.value.trim(), email: val, cargo: '', ativo: true })
      dn.value = de.value = ''
      drawDests()
    }
    const actions = text(form, 'div', '', 'org-form-actions')
    const save = text(actions, 'button', 'Salvar dados institucionais', 'primary')
    save.type = 'submit'
  }

  form.onsubmit = async e => {
    e.preventDefault()
    if (!editable) return
    try {
      const updated = await api(`empresas/${orgId}/institucional`, {
        revisao: Number(inst.revisao),
        razaoSocial: razao.value.trim(),
        cnpj: cnpj.value.trim(),
        cnes: cnes.value.trim(),
        responsavelTecnico: rt.value.trim(),
        registroConselho: cons.value.trim(),
        endereco: end.value.trim(),
        cidadeUf: cid.value.trim(),
        telefone: tel.value.trim(),
        email: em.value.trim(),
        rodapeDocumentos: rod.value.trim(),
        destinatarios: dests
      }, 'PUT')
      renderOrgInstitucional(host, orgId, updated, editable)
      orgSetNotice('Dados institucionais atualizados.')
    } catch (err) {
      orgSetError(err)
    }
  }
}

function renderOrgIdentidade(panel) {
  const o = orgData
  const iv = o.identidadeVisual
  const editable = orgCanEdit()
  const grid = text(panel, 'div', '', 'org-grid')
  const card = text(grid, 'form', '', 'org-card')
  text(card, 'h2', 'Identidade visual (Nível B)')
  text(card, 'p', 'Personaliza cores, tema, sigla e domínio público próprio mantendo a estrutura Hexxon.')

  const titulo = orgField(card, 'Título exibido', 'input', { value: iv.titulo, required: true, maxLength: 100, disabled: !editable })
  const pair1 = text(card, 'div', '', 'pair')
  const sigla = orgField(pair1, 'Sigla (até 3 caracteres)', 'input', { value: iv.sigla || '', maxLength: 3, placeholder: 'EX', disabled: !editable })
  const tema = orgField(pair1, 'Tema preferencial', 'select', { disabled: !editable })
  orgSelectOptions(tema, [['claro', 'Claro'], ['escuro', 'Escuro']], iv.tema)
  const subtitulo = orgField(card, 'Subtítulo', 'input', { value: iv.subtitulo || '', maxLength: 120, placeholder: 'Ex.: Análises Clínicas', disabled: !editable })

  const pairColors = text(card, 'div', '', 'pair')
  const cor1 = orgField(pairColors, 'Cor principal', 'input', { type: 'color', value: iv.corPrimaria, disabled: !editable })
  const cor2 = orgField(pairColors, 'Cor secundária', 'input', { type: 'color', value: iv.corSecundaria, disabled: !editable })

  const domPub = orgField(card, 'Domínio público próprio (opcional)', 'input', {
    value: iv.dominioPublico || '',
    maxLength: 253,
    placeholder: 'laboratorio.example',
    spellcheck: false,
    disabled: !editable
  }, `Endereço interno protegido: ${iv.dominioInterno}. Não use hexxon.com.br como domínio público.`)

  const portalLabel = text(card, 'label', '', 'check')
  const portal = document.createElement('input')
  portal.type = 'checkbox'
  portal.checked = iv.portalResultados
  portal.disabled = !editable
  portalLabel.append(portal, ' Habilitar portal de resultados')

  if (editable) {
    const actions = text(card, 'div', '', 'org-form-actions')
    const save = text(actions, 'button', 'Salvar identidade visual', 'primary')
    save.type = 'submit'
  }

  const previewWrap = text(grid, 'div', '', 'org-card')
  text(previewWrap, 'h2', 'Pré-visualização')
  text(previewWrap, 'p', 'Simulação visual do ambiente da organização.')
  const preview = text(previewWrap, 'div', '', 'preview-card')
  const pBar = text(preview, 'div', '', 'preview-bar')
  const pTitle = text(pBar, 'strong', '')
  const pTag = text(pBar, 'span', '')
  const pBody = text(preview, 'div', '', 'preview-body')
  const pSub = text(pBody, 'p', '')
  const pCta = text(pBody, 'span', 'Entrar no sistema', 'preview-cta')
  const pMeta = text(preview, 'div', '', 'preview-meta')
  const pDom = text(pMeta, 'span', '')
  text(pMeta, 'span', 'powered by Hexxon')

  function syncPreview() {
    preview.classList.toggle('dark', tema.value === 'escuro')
    pBar.style.backgroundColor = cor1.value
    pCta.style.backgroundColor = cor2.value
    pTitle.textContent = (sigla.value.trim() ? sigla.value.trim().toUpperCase() + ' · ' : '') + (titulo.value.trim() || o.nome)
    pTag.textContent = tema.value === 'escuro' ? 'Tema escuro' : 'Tema claro'
    pSub.textContent = subtitulo.value.trim() || (portal.checked ? 'Portal de resultados ativo para clientes.' : 'Acesso interno da equipe.')
    pDom.textContent = domPub.value.trim().toLowerCase() || iv.dominioInterno
  }
  card.oninput = syncPreview
  syncPreview()

  card.onsubmit = async e => {
    e.preventDefault()
    await orgMutate('/identidade-visual', {
      revisao: Number(o.revisao),
      titulo: titulo.value.trim(),
      corPrimaria: cor1.value,
      corSecundaria: cor2.value,
      tema: tema.value,
      sigla: sigla.value.trim().toUpperCase(),
      subtitulo: subtitulo.value.trim(),
      portalResultados: Boolean(portal.checked),
      dominioPublico: domPub.value.trim().toLowerCase() || null
    }, 'Identidade visual atualizada.')
  }
}

function openOrgDialog(title, saveLabel, build, onSubmit) {
  byId('orgDialogTitle').textContent = title
  byId('orgDialogSave').textContent = saveLabel
  byId('orgDialogError').textContent = ''
  const fieldsBox = byId('orgDialogFields')
  fieldsBox.replaceChildren()
  const state = build(fieldsBox)
  orgDialogHandler = async () => {
    const btns = ['orgDialogSave', 'orgDialogCancel', 'orgDialogClose']
    for (const id of btns) byId(id).disabled = true
    byId('orgDialogError').textContent = ''
    try {
      await onSubmit(state)
      orgDialog.close()
    } catch (err) {
      showError('orgDialogError', err)
    } finally {
      for (const id of btns) byId(id).disabled = false
    }
  }
  orgDialog.showModal()
  const first = fieldsBox.querySelector('input,select')
  if (first) first.focus()
}

byId('orgDialogClose').onclick = byId('orgDialogCancel').onclick = () => orgDialog.close()
byId('orgDialogForm').onsubmit = e => {
  e.preventDefault()
  if (orgDialogHandler) orgDialogHandler()
}

function renderOrgUnidades(panel) {
  const o = orgData
  const editable = orgCanEdit()
  const card = text(panel, 'div', '', 'org-card')
  const head = text(card, 'div', '', 'split')
  const info = text(head, 'div', '')
  text(info, 'h2', 'Unidades e filiais')
  text(info, 'p', 'Cada organização mantém ao menos uma unidade principal ativa.')
  if (editable) {
    const add = text(head, 'button', 'Nova unidade', 'primary')
    add.type = 'button'
    add.onclick = () => editOrgUnit(null)
  }
  const list = text(panel, 'div', '', 'org-list')
  for (const u of o.unidades) {
    const row = text(list, 'div', '', 'org-row')
    const main = text(row, 'div', '')
    text(main, 'strong', u.nome)
    text(main, 'small', u.cidade || 'Cidade não informada')
    const badges = text(row, 'div', '', 'org-pills')
    if (u.principal) text(badges, 'span', 'Principal', 'pill avulso')
    text(badges, 'span', u.ativa ? 'Ativa' : 'Inativa', 'pill ' + (u.ativa ? 'vigente' : 'pendente'))
    text(row, 'small', `${u.vinculosAtivos} vínculo(s) ativo(s)`)
    if (editable) {
      const btn = text(row, 'button', 'Editar unidade')
      btn.type = 'button'
      btn.setAttribute('aria-label', 'Editar unidade ' + u.nome)
      btn.onclick = () => editOrgUnit(u)
    } else {
      text(row, 'span', '')
    }
  }
}

function editOrgUnit(unit) {
  const o = orgData
  openOrgDialog(unit ? 'Editar unidade' : 'Nova unidade', unit ? 'Salvar unidade' : 'Adicionar unidade', box => {
    const nome = orgField(box, 'Nome da unidade', 'input', { value: unit?.nome || '', required: true, maxLength: 100 })
    const cidade = orgField(box, 'Cidade', 'input', { value: unit?.cidade || '', maxLength: 100, placeholder: 'Opcional' })
    const pLabel = text(box, 'label', '', 'check')
    const principal = document.createElement('input')
    principal.type = 'checkbox'
    principal.checked = unit ? unit.principal : false
    pLabel.append(principal, ' Definir como unidade principal')
    let ativa = null
    if (unit) {
      const aLabel = text(box, 'label', '', 'check')
      ativa = document.createElement('input')
      ativa.type = 'checkbox'
      ativa.checked = unit.ativa
      aLabel.append(ativa, ' Unidade ativa')
    }
    return { nome, cidade, principal, ativa }
  }, async st => {
    const path = unit ? `/unidades/${unit.id}` : '/unidades'
    const method = unit ? 'PUT' : 'POST'
    const body = unit
      ? { revisao: Number(o.revisao), nome: st.nome.value.trim(), cidade: st.cidade.value.trim(), principal: Boolean(st.principal.checked), ativa: Boolean(st.ativa.checked) }
      : { revisao: Number(o.revisao), nome: st.nome.value.trim(), cidade: st.cidade.value.trim(), principal: Boolean(st.principal.checked) }
    orgData = await api(`empresas/${o.id}${path}`, body, method)
    renderOrganization()
    orgSetNotice(unit ? 'Unidade atualizada.' : 'Unidade adicionada.')
  })
}

function renderOrgFuncionarios(panel) {
  const o = orgData
  const editable = orgCanEdit()
  const card = text(panel, 'div', '', 'org-card')
  const head = text(card, 'div', '', 'split')
  const info = text(head, 'div', '')
  text(info, 'h2', 'Funcionários vinculados')
  text(info, 'p', 'Profissionais desta organização. Vínculos de clientes não concedem acesso ao painel interno da Hexxon.')
  if (editable) {
    const add = text(head, 'button', 'Vincular funcionário', 'primary')
    add.type = 'button'
    add.onclick = () => editOrgEmployee(null)
  }
  const list = text(panel, 'div', '', 'org-list')
  if (!o.funcionarios.length) {
    text(list, 'p', 'Nenhum profissional vinculado.', 'empty')
    return
  }
  for (const f of o.funcionarios) {
    const row = text(list, 'div', '', 'org-row')
    const main = text(row, 'div', '')
    text(main, 'strong', f.nome)
    text(main, 'small', f.identidade + (f.cargo ? ' · ' + f.cargo : ''))
    const scope = text(row, 'div', '')
    text(scope, 'span', orgRoleLabels[f.papel] || f.papel)
    text(scope, 'small', f.unidadeNome || 'Todas as unidades')
    const badges = text(row, 'div', '', 'org-pills')
    text(badges, 'span', f.ativo ? 'Ativo' : 'Suspenso', 'pill ' + (f.ativo ? 'vigente' : 'pendente'))
    const status = f.acessoPortal && f.convite === 'aceito' ? 'Portal aceito' :
      f.convite === 'revogado' ? 'Revogado' : 'Aguardando aceite no portal'
    text(badges, 'span', status, 'pill ' + (status === 'Portal aceito' ? 'vigente' : 'avulso'))
    if (editable) {
      const actions = text(row, 'div', '', 'org-pills')
      const btn = text(actions, 'button', 'Editar vínculo')
      btn.type = 'button'
      btn.setAttribute('aria-label', 'Editar vínculo ' + f.nome)
      btn.onclick = () => editOrgEmployee(f)
      if (f.ativo && f.convite !== 'revogado' && !f.acessoPortal &&
          f.identidade.includes('@') && (!f.unidadeId || o.unidades.some(u=>u.id===f.unidadeId && u.ativa))) {
        const invite = text(actions, 'button', 'Gerar convite')
        invite.type = 'button'
        invite.setAttribute('aria-label', 'Gerar convite de ' + f.nome)
        invite.onclick = () => orgIssueInvite(o, f, invite)
      }
      if (f.ativo && f.acessoPortal && f.convite === 'aceito' &&
          f.identidade.includes('@') && (!f.unidadeId || o.unidades.some(u=>u.id===f.unidadeId && u.ativa))) {
        const rec = text(actions, 'button', 'Recuperar senha')
        rec.type = 'button'
        rec.setAttribute('aria-label', 'Recuperar senha de ' + f.nome)
        rec.onclick = () => orgIssueRecovery(o, f, rec)
      }
    } else {
      text(row, 'span', '')
    }
  }
}

const inviteDialog = byId('inviteDialog')
byId('inviteClose').onclick = () => inviteDialog.close()
inviteDialog.onclose = () => { byId('inviteCode').textContent='' }

async function orgIssueInvite(org, f, button) {
  button.disabled = true
  orgResetMessages()
  try {
    const invite = await api(`empresas/${org.id}/funcionarios/${f.vinculoId}/convite`,{revisao:org.revisao})
    byId('inviteCode').textContent = invite.codigo
    byId('inviteDetails').textContent = f.identidade + ' · ' + new Date(invite.expiraEm).toLocaleString('pt-BR')
    inviteDialog.showModal()
    await loadOrganization(org.id)
  } catch (err) { orgSetError(err) }
  finally { button.disabled=false }
}

async function orgIssueRecovery(org, f, button) {
  button.disabled = true
  orgResetMessages()
  try {
    const rec = await api(`empresas/${org.id}/funcionarios/${f.vinculoId}/recuperacao`,{revisao:org.revisao})
    byId('inviteCode').textContent = rec.codigo
    byId('inviteDetails').textContent = 'Recuperação de senha · ' + f.identidade + ' · expira em ' + new Date(rec.expiraEm).toLocaleString('pt-BR')
    inviteDialog.showModal()
    await loadOrganization(org.id)
  } catch (err) { orgSetError(err) }
  finally { button.disabled=false }
}

function editOrgEmployee(emp) {
  const o = orgData
  openOrgDialog(emp ? 'Editar vínculo' : 'Vincular funcionário', emp ? 'Salvar vínculo' : 'Vincular', box => {
    const nome = orgField(box, 'Nome do profissional', 'input', { value: emp?.nome || '', required: true, maxLength: 100 })
    const email = orgField(box, 'E-mail (identidade)', 'input', {
      type: 'email',
      value: emp?.identidade || '',
      required: !emp,
      readOnly: Boolean(emp),
      maxLength: 254,
      placeholder: 'profissional@exemplo.example'
    }, emp ? 'A identidade permanece fixa neste vínculo.' : 'O mesmo e-mail pode atuar em outras organizações com papéis independentes.')
    const pair1 = text(box, 'div', '', 'pair')
    const papel = orgField(pair1, 'Papel', 'select', {})
    orgSelectOptions(papel, Object.entries(orgRoleLabels), emp?.papel || 'recepcao')
    const unidade = orgField(pair1, 'Unidade', 'select', {})
    const unitOpts = [['', 'Todas as unidades']]
    for (const u of o.unidades) {
      if (u.ativa || (emp && emp.unidadeId === u.id)) unitOpts.push([u.id, u.nome + (u.ativa ? '' : ' (inativa)')])
    }
    orgSelectOptions(unidade, unitOpts, emp?.unidadeId || '')
    const cargo = orgField(box, 'Cargo (opcional)', 'input', { value: emp?.cargo || '', maxLength: 100 })
    let convite = null
    let ativo = null
    if (emp) {
      convite = orgField(box, 'Situação do convite', 'select', {})
      orgSelectOptions(convite, Object.entries(orgInviteLabels), emp.convite)
      const aLabel = text(box, 'label', '', 'check')
      ativo = document.createElement('input')
      ativo.type = 'checkbox'
      ativo.checked = emp.ativo
      aLabel.append(ativo, ' Vínculo ativo')
    }
    return { nome, email, papel, unidade, cargo, convite, ativo }
  }, async st => {
    const body = emp
      ? {
          revisao: Number(o.revisao),
          nome: st.nome.value.trim(),
          unidadeId: st.unidade.value || null,
          papel: st.papel.value,
          cargo: st.cargo.value.trim(),
          ativo: Boolean(st.ativo.checked),
          convite: st.convite.value
        }
      : {
          revisao: Number(o.revisao),
          nome: st.nome.value.trim(),
          email: st.email.value.trim().toLowerCase(),
          unidadeId: st.unidade.value || null,
          papel: st.papel.value,
          cargo: st.cargo.value.trim()
        }
    const path = emp ? `/funcionarios/${emp.vinculoId}` : '/funcionarios'
    const method = emp ? 'PUT' : 'POST'
    orgData = await api(`empresas/${o.id}${path}`, body, method)
    renderOrganization()
    orgSetNotice(emp ? 'Vínculo atualizado.' : 'Profissional vinculado (convite pendente).')
  })
}

function renderOrgContratos(panel) {
  const o = orgData
  const c = o.contratacao
  const editable = orgCanEdit()

  const catalogCard = text(panel, 'div', '', 'org-card')
  text(catalogCard, 'h2', 'Catálogo de produtos Hexxon')
  text(catalogCard, 'p', 'Composição modular da plataforma. Apenas produtos disponíveis podem ser contratados.')
  const catGrid = text(catalogCard, 'div', '', 'catalog-grid')
  for (const item of c.catalogoProdutos) {
    const [label, desc] = orgProductLabels[item.codigo] || [item.codigo, 'Produto']
    const box = text(catGrid, 'div', '', 'catalog-item' + (item.contratado ? ' ativo' : ''))
    text(box, 'strong', label)
    text(box, 'small', desc)
    const tag = item.contratado ? 'Contratado' : item.disponivel ? 'Disponível' : 'Previsto'
    text(box, 'span', tag, 'pill ' + (item.contratado ? 'vigente' : item.disponivel ? 'avulso' : 'pendente'))
  }

  const formEl = text(panel, 'form', '', 'org-card')
  text(formEl, 'h2', 'Contrato, implantação e módulos')
  text(formEl, 'p', 'Clientes avulsos podem contratar o Hexxon Labs posteriormente preservando o mesmo cadastro.')

  const labsCheckLabel = text(formEl, 'label', '', 'check')
  const labsCheck = document.createElement('input')
  labsCheck.type = 'checkbox'
  labsCheck.checked = Boolean(c.assinatura)
  labsCheck.disabled = !editable || Boolean(c.assinatura)
  labsCheckLabel.append(labsCheck, ' Habilitar Hexxon Labs')

  const labsBox = text(formEl, 'fieldset', '')
  const pair1 = text(labsBox, 'div', '', 'pair')
  const plano = orgField(pair1, 'Plano do Labs', 'select', { disabled: !editable })
  orgSelectOptions(plano, [['mensalidade', 'Mensalidade'], ['parceria', 'Parceria gratuita'], ['teste', 'Teste gratuito']], c.assinatura?.plano || 'mensalidade')
  const mensalidade = orgField(pair1, 'Mensalidade (R$)', 'input', {
    type: 'number',
    step: '0.01',
    min: '0',
    max: '1000000',
    inputMode: 'decimal',
    value: ((c.assinatura?.mensalidadeCentavos || 0) / 100).toFixed(2),
    disabled: !editable
  })
  const pair2 = text(labsBox, 'div', '', 'pair')
  const assSit = orgField(pair2, 'Situação da assinatura', 'select', { disabled: !editable })
  orgSelectOptions(assSit, [['pendente', 'Pendente'], ['vigente', 'Vigente'], ['pausada', 'Pausada']], c.assinatura?.situacao || 'pendente')
  const impSit = orgField(pair2, 'Situação da implantação', 'select', { disabled: !editable })
  orgSelectOptions(impSit, [['pendente', 'Pendente'], ['em_preparacao', 'Em preparação'], ['ativa', 'Ativa'], ['falha', 'Falha']], c.assinatura?.implantacaoSituacao || 'pendente')

  text(labsBox, 'p', 'Módulos habilitados do Hexxon Labs', 'org-note')
  const modGrid = text(labsBox, 'div', '', 'modules-grid')
  const modChecks = {}
  const existingMods = c.assinatura?.modulosLabs || [
    { codigo: 'controle_qualidade', habilitado: true },
    { codigo: 'estoque_reagentes', habilitado: true },
    { codigo: 'manutencao_temperaturas', habilitado: true },
    { codigo: 'integracao_cobas', habilitado: false },
    { codigo: 'recepcao_resultados', habilitado: false },
    { codigo: 'financeiro_ia', habilitado: false }
  ]
  for (const m of existingMods) {
    const [mName, mDesc] = orgModuleLabels[m.codigo] || [m.codigo, '']
    const lbl = text(modGrid, 'label', '', 'module-opt')
    const cb = document.createElement('input')
    cb.type = 'checkbox'
    cb.checked = m.habilitado
    cb.disabled = !editable
    const txt = text(lbl, 'span', '')
    text(txt, 'strong', mName)
    text(txt, 'small', mDesc)
    lbl.prepend(cb)
    modChecks[m.codigo] = cb
  }

  const projTitle = text(formEl, 'h2', 'Projeto avulso')
  projTitle.style.marginTop = '22px'
  const projTipo = orgField(formEl, 'Tipo de projeto', 'select', { disabled: !editable })
  const projOpts = c.projetoAvulso
    ? [['site', 'Site personalizado'], ['software', 'Software sob medida']]
    : [['', 'Sem projeto'], ['site', 'Site personalizado'], ['software', 'Software sob medida']]
  orgSelectOptions(projTipo, projOpts, c.projetoAvulso?.tipo || '')

  const projBox = text(formEl, 'fieldset', '')
  const pair3 = text(projBox, 'div', '', 'pair')
  const criacao = orgField(pair3, 'Criação única (R$)', 'input', {
    type: 'number', step: '0.01', min: '0', max: '1000000', inputMode: 'decimal',
    value: ((c.projetoAvulso?.criacaoCentavos || 0) / 100).toFixed(2),
    disabled: !editable
  })
  const manutencao = orgField(pair3, 'Manutenção mensal (R$)', 'input', {
    type: 'number', step: '0.01', min: '0', max: '1000000', inputMode: 'decimal',
    value: ((c.projetoAvulso?.manutencaoCentavos || 0) / 100).toFixed(2),
    disabled: !editable
  })
  const mantLabel = text(projBox, 'label', '', 'check')
  const mantAtiva = document.createElement('input')
  mantAtiva.type = 'checkbox'
  mantAtiva.checked = Boolean(c.projetoAvulso?.manutencaoAtiva)
  mantAtiva.disabled = !editable
  mantLabel.append(mantAtiva, ' Manutenção mensal ativa (entra na receita vigente)')

  function syncContract() {
    labsBox.hidden = labsBox.disabled = !labsCheck.checked
    const isMensal = plano.value === 'mensalidade'
    mensalidade.disabled = !editable || !isMensal
    if (!isMensal) mensalidade.value = '0.00'
    projBox.hidden = projBox.disabled = !projTipo.value
  }
  labsCheck.onchange = syncContract
  plano.onchange = syncContract
  projTipo.onchange = syncContract
  syncContract()

  if (editable) {
    const actions = text(formEl, 'div', '', 'org-form-actions')
    const save = text(actions, 'button', 'Salvar contrato e módulos', 'primary')
    save.type = 'submit'
  }
  formEl.onsubmit = async e => {
    e.preventDefault()
    const cents = field => {
      const val = Number(field.value)
      return Number.isFinite(val) ? Math.round(val * 100) : 0
    }
    const useLabs = Boolean(labsCheck.checked)
    const modulos = useLabs
      ? Object.entries(modChecks).filter(([, cb]) => cb.checked).map(([code]) => code)
      : []
    const pTipo = projTipo.value || null
    await orgMutate('/contratacao', {
      revisao: Number(o.revisao),
      labs: useLabs,
      plano: useLabs ? plano.value : null,
      assinaturaSituacao: useLabs ? assSit.value : null,
      mensalidadeCentavos: useLabs && plano.value === 'mensalidade' ? cents(mensalidade) : 0,
      implantacaoSituacao: useLabs ? impSit.value : null,
      modulosLabs: modulos,
      projetoTipo: pTipo,
      criacaoCentavos: pTipo ? cents(criacao) : 0,
      manutencaoCentavos: pTipo ? cents(manutencao) : 0,
      manutencaoAtiva: pTipo ? Boolean(mantAtiva.checked) : false
    }, 'Contrato e módulos atualizados.')
  }
}

function renderOrgPermissoes(panel) {
  const o = orgData
  const editable = orgCanEdit()
  const formEl = text(panel, 'form', '', 'org-card')
  text(formEl, 'h2', 'Permissões específicas da organização')
  text(formEl, 'p', 'Cada cliente define sua própria matriz por papel. O papel Administrador mantém sempre a gestão de equipe e unidades.')
  text(formEl, 'p', 'A consulta ao controle de qualidade é necessária para as demais ações de CQ. Desmarcá-la suspende o acesso sem apagar as escolhas do papel. Para conciliar lotes importados, habilite também a operação de estoque.')
  const grid = text(formEl, 'div', '', 'perm-grid')
  const boxes = []
  const lookup = new Map(o.permissoes.map(p => [p.papel + ':' + p.permissao, p.permitido]))

  for (const [roleKey, roleName] of Object.entries(orgRoleLabels)) {
    const roleCard = text(grid, 'div', '', 'perm-role')
    text(roleCard, 'h3', roleName)
    for (const [permKey, permName] of Object.entries(orgPermLabels)) {
      const locked = roleKey === 'administrador' && permKey === 'gerir_equipe_unidades'
      const lbl = text(roleCard, 'label', '', 'check')
      const cb = document.createElement('input')
      cb.type = 'checkbox'
      cb.checked = locked ? true : Boolean(lookup.get(roleKey + ':' + permKey))
      cb.disabled = !editable || locked
      cb.dataset.papel = roleKey
      cb.dataset.permissao = permKey
      lbl.append(cb, ' ' + permName + (locked ? ' (obrigatória)' : ''))
      boxes.push(cb)
    }
    const read=roleCard.querySelector('[data-permissao="consultar_cq"]')
    const stock=roleCard.querySelector('[data-permissao="operar_qualidade_estoque"]')
    const sync=()=>{
      roleCard.querySelector('[data-permissao="conciliar_estoque"]').disabled=!editable || !stock.checked
      for (const item of roleCard.querySelectorAll('[data-permissao$="_cq"]'))
        if (item!==read) item.disabled=!editable || !read.checked
    }
    stock.onchange=read.onchange=sync
    sync()
  }
  const changed=()=>boxes.filter(cb=>cb.checked!==lookup.get(cb.dataset.papel+':'+cb.dataset.permissao))
  if (editable) {
    const actions = text(formEl, 'div', '', 'org-form-actions')
    const save = text(actions, 'button', 'Salvar permissões', 'primary')
    save.type = 'submit'
    save.disabled=true
    formEl.addEventListener('change',()=>{ save.disabled=!changed().length })
  }
  formEl.onsubmit = async e => {
    e.preventDefault()
    const changes=changed()
    if (!editable || !changes.length) return
    await orgMutate('/permissoes', {
      revisao: Number(o.revisao),
      permissoes: changes.map(cb => ({
        papel: cb.dataset.papel,
        permissao: cb.dataset.permissao,
        permitido: cb.checked
      }))
    }, 'Permissões da organização atualizadas.')
  }

  const auditCard = text(panel, 'div', '', 'org-card org-events')
  text(auditCard, 'h2', 'Histórico da organização')
  text(auditCard, 'p', 'Últimos 30 eventos registrados nesta organização.')
  if (!o.eventos.length) {
    text(auditCard, 'p', 'Nenhum evento registrado.', 'empty')
    return
  }
  for (const ev of o.eventos) {
    const row = text(auditCard, 'div', '', 'event')
    text(row, 'small', new Date(ev.instante).toLocaleString('pt-BR'))
    text(row, 'strong', ev.acao)
    text(row, 'span', ev.autor)
  }
}

byId('orgBack').onclick = async () => {
  if(office.origin())return office.back()
  await openPage('customers')
  if(byId('customers').hidden)return
  const row=Array.from(byId('rows').children).find(item=>item.dataset.client===returnClient)
  const target=row||byId('search')
  target.focus()
}
byId('orgReload').onclick = () => {
  orgResetMessages()
  loadOrganization()
}
for (const btn of document.querySelectorAll('[data-org-tab]')) {
  btn.onclick = () => {
    orgTab = btn.dataset.orgTab
    orgResetMessages()
    renderOrganization()
  }
}
