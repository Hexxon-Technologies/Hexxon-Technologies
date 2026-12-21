'use strict'

const roles = {
  ADMIN: ['Administração','Consulta e cadastra clientes, gerencia a equipe e vê o histórico.'],
  COMERCIAL: ['Comercial','Consulta clientes e valores e cadastra novos clientes.'],
  CONSULTA: ['Consulta','Pode consultar clientes e valores. Não pode modificar cadastros.'],
  TROCA: ['Primeiro acesso','Troque a senha temporária para acessar o painel.']
}
const person = byId('person')
const sessionChannel = new BroadcastChannel('hexxon-admin')
let session, selectedUser, idle
sessionChannel.onmessage = () => location.reload()

function restart() {
  sessionChannel.postMessage('refresh')
  location.reload()
}

async function authorized(path,options={}) {
  const headers = new Headers(options.headers)
  if (options.method) headers.set('X-CSRF-TOKEN',session.csrf)
  const r = await fetch(path,{...options,headers,cache:'no-store'})
  if (r.status===401 && path!=='/api/login') {
    location.reload()
    throw new Error('A sessão terminou.')
  }
  if (session?.conta && r.ok) {
    clearTimeout(idle)
    idle=setTimeout(()=>location.reload(),30*60*1000+1000)
  }
  return r
}

async function api(path,body,method='POST') {
  const formData = body instanceof URLSearchParams
  const options = body===undefined ? {} : {
    method,
    headers:formData ? {} : {'Content-Type':'application/json'},
    body:formData ? body : JSON.stringify(body)
  }
  const r = await authorized('/api/'+path,options)
  const data = await r.text()
  const result = data ? JSON.parse(data) : null
  if (!r.ok) throw new Error(result?.erro || 'Confira os dados e tente novamente.')
  return result
}

function showError(id,err) {
  byId(id).textContent = err instanceof TypeError ? 'Verifique a conexão com o painel.' : err.message
}

const smallScreen=matchMedia('(max-width:960px)')
function showRail(open){
  const mobile=smallScreen.matches
  byId('adminRail').hidden=!session?.conta || (mobile&&!open)
  byId('adminContent').inert=mobile&&open
  byId('shade').hidden=!(mobile&&open)
  byId('showMenu').setAttribute('aria-expanded',String(mobile&&open))
  if(mobile&&open) byId('hideMenu').focus()
}
function dismissRail(){
  showRail(false)
  byId('showMenu').focus()
}
byId('showMenu').onclick=()=>showRail(true)
byId('hideMenu').onclick=byId('shade').onclick=dismissRail
smallScreen.onchange=()=>showRail(false)
document.addEventListener('keydown',event=>{
  if(event.key==='Escape'&&!byId('shade').hidden)dismissRail()
})
byId('density').onclick=event=>{
  const compact=document.body.classList.toggle('compact')
  event.currentTarget.setAttribute('aria-pressed',String(compact))
}
function filterMembers(){
  const query=hxNormalize(byId('teamQuery').value)
  let count=0
  for(const row of byId('members').children){
    row.hidden=!hxNormalize(Array.from(row.children,cell=>cell.textContent).join(' ')).includes(query)
    if(!row.hidden)count++
  }
  byId('teamCount').textContent=count===0?'Nenhum usuário encontrado':count===1?'1 usuário':count+' usuários'
}
byId('teamQuery').oninput=filterMembers

async function openPage(page) {
  showRail(false)
  office.leave()
  byId('accessError').textContent=''
  byId('organization').hidden=true
  for (const [name,nav] of [['customers','clientsNav'],['intel','intelNav'],['team','teamNav'],['account','accountNav']]) {
    byId(name).hidden = page!==name
    if(page===name){
      byId(nav).setAttribute('aria-current','page')
      byId('pageTitle').textContent=byId(nav).textContent
    }else byId(nav).removeAttribute('aria-current')
  }
  byId('passwordForm').reset()
  byId('passwordError').textContent=''
  byId('density').hidden=page==='account'
  const heading=byId(page).querySelector('h1')
  heading.tabIndex=-1
  heading.focus({preventScroll:true})
  window.scrollTo(0,0)
  if (page==='customers') await load()
  if (page==='team') await loadTeam()
  if (page==='intel') await intelligence.load()
}

async function initialize() {
  session=await api('sessao')
  byId('environment').textContent=session.ambiente==='dev' ? 'Desenvolvimento' : 'Homologação'
  byId('localStatus').textContent=byId('environment').textContent+' · Dados fictícios'
  const user=session.conta
  if (!user) {
    if (session.primeiroAcesso) {
      section('initial',true)
      byId('gateTitle').textContent='Criar primeira conta'
      byId('gateHint').textContent='Use o código de configuração deste ambiente e escolha uma senha de 15 a 128 caracteres. Esta conta terá acesso administrativo.'
      byId('loginPassword').minLength=15
      byId('loginPassword').autocomplete='new-password'
      byId('confirmLabel').hidden=byId('setupConfirm').disabled=false
      byId('enter').textContent='Criar conta e entrar'
    }
    byId('gate').hidden=false
    return
  }
  document.body.classList.add('signed-in')
  byId('guestHeader').hidden=true
  byId('contextBar').hidden=false
  byId('accessNav').hidden=false
  byId('userNameLabel').textContent=user.nome
  byId('userInitial').textContent=user.nome.trim()[0].toUpperCase()
  byId('userRole').textContent=roles[user.perfil][0]
  byId('who').textContent=[user.nome,user.email,roles[user.perfil][0]].join(' · ')
  byId('new').hidden=!['ADMIN','COMERCIAL'].includes(user.perfil)
  byId('intelNav').hidden=byId('intelNew').hidden=user.perfil!=='ADMIN'
  byId('teamNav').hidden=user.perfil!=='ADMIN'
  const temporary=user.perfil==='TROCA'
  byId('clientsNav').hidden=temporary
  byId('passwordHint').textContent=temporary ? roles.TROCA[1] : 'Após a alteração, entre novamente em todos os dispositivos.'
  if(temporary)await openPage('account')
  else office.start(user.perfil)
}

byId('loginForm').onsubmit=async event=>{
  event.preventDefault()
  byId('enter').disabled=true
  byId('loginError').textContent=''
  const email=byId('loginEmail').value.trim()
  const senha=byId('loginPassword').value
  try {
    if (session.primeiroAcesso) {
      if (senha!==byId('setupConfirm').value) throw new Error('As senhas não coincidem.')
      await api('iniciar',{codigo:byId('setupCode').value.trim(),nome:byId('setupName').value,email,senha})
      session.primeiroAcesso=false
      section('initial',false)
      byId('setupCode').value=''
      byId('loginPassword').autocomplete='current-password'
      byId('confirmLabel').hidden=byId('setupConfirm').disabled=true
      byId('gateTitle').textContent='Entrar no painel'
      byId('gateHint').textContent='Sua conta foi criada. Entre com seu e-mail e senha.'
      byId('enter').textContent='Entrar'
    }
    await api('login',new URLSearchParams({username:email,password:senha}))
    restart()
  } catch(err) {
    showError('loginError',err)
    byId('loginPassword').value=''
    byId('setupConfirm').value=''
    byId('enter').disabled=false
  }
}

byId('logout').onclick=async()=>{
  try { await api('sair',{}); restart() }
  catch(err) { showError('accessError',err) }
}
byId('passwordForm').onsubmit=async event=>{
  event.preventDefault()
  const nova=byId('newPassword').value
  try {
    if (nova!==byId('repeatPassword').value) throw new Error('As senhas não coincidem.')
    await api('senha',{atual:byId('oldPassword').value,nova})
    restart()
  } catch(err) { showError('passwordError',err) }
}
byId('teamNav').onclick=()=>openPage('team')
byId('clientsNav').onclick=()=>openPage('customers')
byId('accountNav').onclick=()=>openPage('account')

async function loadTeam() {
  const list=byId('members'), log=byId('events')
  list.replaceChildren()
  log.replaceChildren()
  try {
    const [users,events]=await Promise.all([api('usuarios'),api('historico')])
    for (const u of users) {
      const self=u.id===session.conta.id
      const row=text(list,'div','','member')
      const name=text(row,'div','')
      text(name,'strong',u.nome+(self?' · Você':''))
      text(name,'small',u.email)
      text(row,'span',roles[u.perfil][0])
      const status=!u.ativo ? 'Suspensa' : !u.temporariaAte ? 'Ativa' :
        Date.parse(u.temporariaAte)<Date.now() ? 'Senha expirada' : 'Troca pendente'
      text(row,'span',status,'pill '+(status==='Ativa'?'vigente':'pendente'))
      const button=text(row,'button',self?'Minha senha':'Editar')
      button.setAttribute('aria-label',self?'Minha senha':'Editar '+u.nome)
      button.onclick=()=>self?openPage('account'):editUser(u)
    }
    filterMembers()
    for (const e of events) {
      const row=text(log,'div','','event')
      text(row,'small',new Date(e.instante).toLocaleString('pt-BR'))
      text(row,'strong',e.acao)
      text(row,'span',e.autor===e.alvo ? e.autor : e.autor+' → '+e.alvo)
    }
  } catch(err) { showError('accessError',err) }
}

function editUser(u=null) {
  selectedUser=u
  byId('userForm').hidden=false
  byId('credential').hidden=true
  byId('userError').textContent=''
  byId('personTitle').textContent=u?'Editar acesso':'Novo usuário'
  byId('userName').value=u?.nome||''
  byId('userEmail').value=u?.email||''
  byId('userName').readOnly=byId('userEmail').readOnly=Boolean(u)
  byId('profile').value=u?.perfil||'CONSULTA'
  byId('profile').onchange()
  byId('activeLabel').hidden=!u
  byId('active').checked=u?.ativo??true
  byId('resetPass').hidden=!u?.ativo
  byId('userHint').textContent=u?'Mudar o perfil ou suspender a conta encerra o acesso nas sessões abertas.':'Você receberá uma senha temporária válida por 24 horas. Nenhum e-mail será enviado.'
  byId('saveUser').textContent=u?'Salvar acesso':'Criar usuário'
  person.showModal()
  byId(u?'profile':'userName').focus()
}
byId('profile').onchange=()=>{ byId('rights').textContent=roles[byId('profile').value][1] }
byId('addUser').onclick=()=>editUser()
byId('done').onclick=byId('dismiss').onclick=()=>person.close()
person.onclose=()=>{ byId('temp').textContent=''; selectedUser=null }
person.oncancel=e=>{ if (byId('saveUser').disabled) e.preventDefault() }

async function saveUser(reset=false) {
  const u=selectedUser
  const perfil=byId('profile').value
  const ativo=byId('active').checked
  if (reset && !confirm('Invalidar a senha atual e gerar uma nova para '+u.email+'?')) return
  if (!reset && u?.ativo && !ativo && !confirm('Suspender o acesso de '+u.email+'?')) return
  const buttons=['saveUser','dismiss','resetPass']
  for (const id of buttons) byId(id).disabled=true
  byId('userError').textContent=''
  try {
    let result
    if (reset) result=await api('usuarios/'+u.id+'/redefinir',{versao:u.versao})
    else if (u) await api('usuarios/'+u.id,{perfil,ativo,versao:u.versao},'PUT')
    else result=await api('usuarios',{nome:byId('userName').value,email:byId('userEmail').value,perfil})
    if (result) {
      byId('userForm').hidden=true
      byId('credential').hidden=false
      byId('personTitle').textContent='Senha temporária'
      byId('credentialHint').textContent=result.usuario.email+' · Válida por 24 horas'
      byId('temp').textContent=result.temporaria
      byId('done').focus()
    } else person.close()
    await loadTeam()
  } catch(err) { showError('userError',err) }
  finally { for (const id of buttons) byId(id).disabled=false }
}
byId('userForm').onsubmit=e=>{e.preventDefault();saveUser()}
byId('resetPass').onclick=()=>saveUser(true)
window.addEventListener('pageshow',e=>{ if (e.persisted) location.reload() })
initialize().catch(err=>showError('accessError',err))
