'use strict'
/*
 * SanalDepo uctan uca testi: gercek sunucu acar, botlarla oynar, esya sayar.
 * Ortam: MC (surum), SERVER_JAR, PLUGIN_JAR, OLD_JAR (istege bagli), DB=sqlite|mysql, FORMAT=AUTO|BUKKIT
 */
const { spawn, execFileSync } = require('child_process')
const fs = require('fs')
const path = require('path')
const mineflayer = require('mineflayer')

const MC = process.env.MC
const DB = process.env.DB || 'sqlite'
const FORMAT = process.env.FORMAT || 'AUTO'
const DIR = path.resolve('sunucu')
const DATA = path.join(DIR, 'plugins', 'SanalDepo')
const minor = Number(MC.split('.')[1])
const patch = Number(MC.split('.')[2] || 0)
const COMPONENTS = minor > 20 || (minor === 20 && patch >= 5)
const FLAT_ENCHANTS = minor > 21 || (minor === 21 && patch >= 5)
const TOTAL = 64

let server = null
let log = ''
let expectErrors = false
let logStart = 0
const failures = []
let passed = 0

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms))

function check (name, ok, detail) {
  if (ok) { passed++; console.log('  OK   ' + name) } else {
    failures.push(name)
    console.log('  HATA ' + name + (detail === undefined ? '' : '  -> ' + JSON.stringify(detail)))
  }
}

async function until (fn, what, ms = 15000) {
  const end = Date.now() + ms
  while (Date.now() < end) {
    const v = await fn()
    if (v) return v
    await sleep(50)
  }
  throw new Error('Zaman asimi: ' + what)
}

// ------------------------------------------------------------------ sunucu
function writeConfig (gecikme = 0) {
  fs.mkdirSync(DATA, { recursive: true })
  // Bilerek eksik birakildi: geri kalan her sey jar'daki varsayilanlardan gelmeli
  fs.writeFileSync(path.join(DATA, 'config.yml'), `veritabani:
  tur: ${DB.toUpperCase()}
  esya-formati: ${FORMAT}
  yukleme-gecikmesi-tick: ${gecikme}
  mysql:
    kullanici: "root"
    sifre: "root"
depo:
  maksimum-hak: 5
  yasakli-esyalar: [BEDROCK]
`)
}

function prepare () {
  fs.rmSync(DIR, { recursive: true, force: true })
  fs.mkdirSync(path.join(DIR, 'plugins'), { recursive: true })
  fs.writeFileSync(path.join(DIR, 'eula.txt'), 'eula=true\n')
  fs.writeFileSync(path.join(DIR, 'server.properties'), [
    'online-mode=false', 'server-port=25599', 'level-type=flat', 'spawn-protection=0', 'view-distance=3',
    'simulation-distance=3', 'gamemode=survival', 'difficulty=peaceful', 'allow-nether=false',
    'enforce-secure-profile=false', 'generate-structures=false', 'sync-chunk-writes=false', 'max-players=10'].join('\n'))
  fs.writeFileSync(path.join(DIR, 'bukkit.yml'), 'settings:\n  allow-end: false\n  connection-throttle: -1\n')
  writeConfig()
}

function install (jar) {
  for (const f of fs.readdirSync(path.join(DIR, 'plugins'))) {
    if (f.endsWith('.jar')) fs.unlinkSync(path.join(DIR, 'plugins', f))
  }
  fs.copyFileSync(jar, path.join(DIR, 'plugins', 'SanalDepo.jar'))
}

async function start (retry = true) {
  const from = log.length
  server = spawn('java', ['-Xmx1500M', '-Dterminal.jline=false', '-Dterminal.ansi=false', '-jar', path.resolve(process.env.SERVER_JAR), 'nogui'], { cwd: DIR })
  server.exited = new Promise(resolve => server.once('exit', resolve))
  server.stdout.on('data', d => { log += d })
  server.stderr.on('data', d => { log += d })
  let dead = false
  server.exited.then(() => { dead = true })
  // 1.16.5 + Java 8 bazen eklentiler yuklenmeden once kendi kendine kilitlenir; yalnizca o durumda tekrar denenir
  const early = Date.now() + 90000
  const stuck = () => retry && Date.now() > early && !/sanaldepo/i.test(log.slice(from))
  const up = await until(() => {
    if (dead) throw new Error('Sunucu acilmadi')
    return / Done \(/.test(log.slice(from)) ? 'acildi' : stuck() && 'takildi'
  }, 'sunucu acilisi', 240000)
  if (up === 'takildi') {
    console.log('  (sunucu eklentiler yuklenmeden takildi, yeniden aciliyor)')
    await kill()
    return start(false)
  }
  return log.slice(from)
}

const say = cmd => server.stdin.write(cmd + '\n')

async function ask (cmd, re, ms = 8000) {
  const from = log.length
  say(cmd)
  return until(() => log.slice(from).match(re), cmd, ms)
}

async function stop () {
  say('stop')
  await Promise.race([server.exited, sleep(120000).then(() => { throw new Error('Sunucu kapanmadi') })])
}

async function kill () {
  server.kill('SIGKILL')
  await server.exited
}

/** Oyuncunun envanterindeki esya sayisi - sunucunun kendi sayimi. */
async function count (name, item) {
  const m = await ask(`clear ${name} minecraft:${item} 0`, /Found (\d+) matching|No items were found/)
  return m[1] ? Number(m[1]) : 0
}

// ------------------------------------------------------------------ bot
async function join (username) {
  const bot = mineflayer.createBot({ host: '127.0.0.1', port: 25599, username, version: MC, auth: 'offline', physicsEnabled: false })
  bot.msgs = []
  bot.on('message', m => bot.msgs.push(m.toString()))
  bot.on('error', e => console.log('  [bot ' + username + '] ' + e.message))
  bot.on('kicked', r => console.log('  [bot ' + username + '] atildi: ' + JSON.stringify(r)))
  await until(() => bot.entity && bot.inventory, username + ' girisi', 30000)
  await sleep(1200)
  return bot
}

async function quit (bot) {
  const from = log.length
  bot.quit()
  await until(() => log.slice(from).includes(bot.username + ' left the game'), bot.username + ' cikisi')
  await sleep(300)
}

const opened = (bot, ms = 6000) => new Promise((resolve, reject) => {
  const t = setTimeout(() => { bot.removeListener('windowOpen', on); reject(new Error(bot.username + ': pencere acilmadi, son mesajlar: ' + bot.msgs.slice(-3).join(' | '))) }, ms)
  function on (w) { clearTimeout(t); setTimeout(() => resolve(w), 200) }
  bot.once('windowOpen', on)
})

async function open (bot, cmd) {
  await sleep(450)
  const p = opened(bot)
  bot.chat(cmd)
  return p
}

async function refused (bot, cmd, re) {
  await sleep(450)
  bot.msgs.length = 0
  let win = null
  const on = w => { win = w }
  bot.once('windowOpen', on)
  bot.chat(cmd)
  await sleep(900)
  bot.removeListener('windowOpen', on)
  return !win && bot.msgs.some(m => re.test(m))
}

async function click (bot, slot, button = 0, mode = 0) {
  try { await Promise.race([bot.clickWindow(slot, button, mode), sleep(1500)]) } catch (e) { /* iptal edilen tiklama */ }
  await sleep(200)
}
const shift = (bot, slot) => click(bot, slot, 0, 1)

async function close (bot) {
  if (bot.currentWindow) bot.closeWindow(bot.currentWindow)
  await sleep(500)
}

const inVault = (w, item) => w.slots.slice(0, 54).filter(s => s && s.name === item).reduce((a, s) => a + s.count, 0)
const findIn = (w, item, from, to) => { for (let i = from; i < to; i++) if (w.slots[i] && w.slots[i].name === item) return i; throw new Error(item + ' bulunamadi') }
const fromInv = (w, item) => findIn(w, item, 54, 90)
const fromVault = (w, item) => findIn(w, item, 0, 54)

async function vaultCount (bot, cmd, item) {
  const w = await open(bot, cmd)
  const n = inVault(w, item)
  await close(bot)
  return n
}

// ------------------------------------------------------------------ veritabani
const sql = q => DB === 'mysql'
  ? execFileSync('mysql', ['-uroot', '-proot', '-h127.0.0.1', '-N', 'minecraft', '-e', q], { stdio: ['ignore', 'pipe', 'ignore'] }).toString().trim()
  : execFileSync('sqlite3', [path.join(DATA, 'depolar.db'), q]).toString().trim()

// ------------------------------------------------------------------ esyalar
const SWORD = !COMPONENTS
  ? 'diamond_sword{Enchantments:[{id:"minecraft:sharpness",lvl:5s}],display:{Name:\'{"text":"Efsane"}\'}}'
  : FLAT_ENCHANTS ? 'diamond_sword[enchantments={sharpness:5},custom_name="Efsane"]'
    : 'diamond_sword[enchantments={levels:{sharpness:5}},custom_name=\'"Efsane"\']'
const shulker = (color, item, n) => COMPONENTS
  ? `${color}_shulker_box[container=[{slot:0,item:{id:"minecraft:${item}",count:${n}}}]]`
  : `${color}_shulker_box{BlockEntityTag:{Items:[{Slot:0b,id:"minecraft:${item}",Count:${n}b}]}}`

async function nbt (name) {
  const m = await ask(`data get entity ${name} Inventory`, /has the following entity data: (.*)/)
  return m[1]
}

// ------------------------------------------------------------------ testler
async function main () {
  prepare()
  if (DB === 'mysql') execFileSync('mysql', ['-uroot', '-proot', '-h127.0.0.1', '-e', 'DROP DATABASE IF EXISTS minecraft; CREATE DATABASE minecraft'], { stdio: 'ignore' })

  let expected = 0
  if (process.env.OLD_JAR) {
    console.log('# v1.0.0 veritabanindan yukseltme')
    install(process.env.OLD_JAR)
    await start()
    const ali = await join('Ali')
    say('give Ali diamond 64')
    say('give Ali ' + SWORD)
    await sleep(500)
    const w = await open(ali, '/depo 1')
    await shift(ali, fromInv(w, 'diamond'))
    await shift(ali, fromInv(w, 'diamond_sword'))
    await close(ali)
    await quit(ali)
    await stop()
    expected = 64
    logStart = log.length // eski surumun gunlugu sayilmaz
  }

  console.log('# acilis')
  install(process.env.PLUGIN_JAR)
  const boot = await start()
  check('eklenti acildi', /SanalDepo v[\d.]+ aktif/.test(boot), boot.split('\n').filter(l => l.includes('SanalDepo')))
  say('op Yonetici')
  let ali = await join('Ali')
  const admin = await join('Yonetici')
  let w

  if (expected) {
    w = await open(ali, '/depo 1')
    check('v1.0.0 deposu yeni surumde okundu', inVault(w, 'diamond') === 64 && inVault(w, 'diamond_sword') === 1)
    await shift(ali, fromVault(w, 'diamond'))
    await shift(ali, fromVault(w, 'diamond_sword'))
    await close(ali)
    const data = await nbt('Ali')
    check('v1.0.0 esyasinin buyusu ve adi korundu', /sharpness/.test(data) && /Efsane/.test(data), data.slice(0, 300))
    say('clear Ali')
    await sleep(300)
  }

  console.log('# menu')
  w = await open(ali, '/depo')
  check('menu 54 slot', w.slots.length === 90, w.slots.length)
  check('kenarlar dolu', [0, 1, 8, 9, 17, 45, 53].every(i => w.slots[i] && /glass_pane/.test(w.slots[i].name)))
  check('koseler farkli renk', w.slots[0].name === 'light_blue_stained_glass_pane' && w.slots[1].name !== w.slots[0].name)
  check('1. depo sandik, 2-5 kilitli, sirali adet', w.slots[10].name === 'chest' && [11, 12, 13, 14].every((s, i) => w.slots[s].name === 'barrier' && w.slots[s].count === i + 2),
    [10, 11, 12, 13, 14].map(s => w.slots[s] && w.slots[s].name + 'x' + w.slots[s].count))
  check('maksimum-hak sonrasi bos', !w.slots[15] && !w.slots[43])
  check('bilgi simgesi', w.slots[49] && w.slots[49].name === 'player_head')
  for (const [slot, button, mode] of [[0, 0, 0], [1, 0, 1], [49, 1, 0], [2, 3, 2], [3, 40, 2], [4, 0, 6], [11, 0, 0], [5, 0, 4]]) await click(ali, slot, button, mode)
  await close(ali)
  let stolen = 0
  for (const i of ['gray_stained_glass_pane', 'black_stained_glass_pane', 'light_blue_stained_glass_pane', 'player_head', 'chest', 'barrier']) stolen += await count('Ali', i)
  check('menuden esya alinamiyor', stolen === 0, stolen)
  check('kilitli depo mesaji', ali.msgs.some(m => /kilitli/i.test(m)), ali.msgs.slice(-3))

  console.log('# menuden acma, koyma, alma, menuye donus')
  say(`give Ali diamond ${TOTAL}`)
  await sleep(400)
  w = await open(ali, '/depo')
  let next = opened(ali)
  await click(ali, 10)
  w = await next
  check('menuden 1. depo acildi, bos', w.slots.length === 90 && w.slots.slice(0, 54).every(s => !s))
  await shift(ali, fromInv(w, 'diamond'))
  next = opened(ali)
  ali.closeWindow(ali.currentWindow)
  w = await next
  check('kapaninca menuye dondu', w.slots[10] && w.slots[10].name === 'chest')
  await close(ali)
  check('koyulan esya envanterden cikti', await count('Ali', 'diamond') === 0)
  w = await open(ali, '/depo 1')
  check('/depo 1 ayni icerigi gosteriyor', inVault(w, 'diamond') === TOTAL, inVault(w, 'diamond'))
  await click(ali, fromVault(w, 'diamond'), 1) // yarisini imlece al
  await click(ali, 60) // envantere koy
  await close(ali)
  check('yarisi alindi', await count('Ali', 'diamond') === TOTAL / 2)
  check('yarisi depoda', await vaultCount(ali, '/depo 1', 'diamond') === TOTAL / 2)

  console.log('# hak ve yetki')
  check('hakki olmayan depo reddedildi', await refused(ali, '/depo 2', /erisimin yok/))
  check('gecersiz numara reddedildi', await refused(ali, '/depo 0', /Gecersiz/) && await refused(ali, '/depo 99999', /Gecersiz/))
  check('oyuncu baskasinin deposunu acamiyor', await refused(ali, '/depo Yonetici 1', /SanalDepo/))
  check('OP maksimum-hak sinirini asamiyor', await refused(admin, '/depo 6', /Gecersiz/))
  await open(admin, '/depo 5'); await close(admin)
  check('OP 5. depoyu aciyor', true)

  console.log('# yasakli esya')
  say('give Ali bedrock 3')
  say('give Ali ' + shulker('red', 'bedrock', 2))
  say('give Ali ' + shulker('blue', 'emerald', 7))
  say('give Ali ' + SWORD)
  await sleep(500)
  w = await open(ali, '/depo 1')
  await shift(ali, fromInv(w, 'bedrock'))
  await shift(ali, fromInv(w, 'red_shulker_box'))
  await shift(ali, fromInv(w, 'blue_shulker_box'))
  await shift(ali, fromInv(w, 'diamond_sword'))
  await close(ali)
  check('yasakli esya ve yasakli iceren shulker girmedi', await count('Ali', 'bedrock') === 3 && await count('Ali', 'red_shulker_box') === 1)
  check('normal shulker ve kilic girdi', await count('Ali', 'blue_shulker_box') === 0 && await count('Ali', 'diamond_sword') === 0)

  console.log('# ayni depoya iki kisi')
  const total = async () => await count('Ali', 'diamond') + await count('Yonetici', 'diamond')
  w = await open(ali, '/depo 1')
  let wa = await open(admin, '/depo Ali 1')
  check('yonetici ayni icerigi goruyor', inVault(wa, 'diamond') === TOTAL / 2)
  const s1 = fromVault(w, 'diamond')
  await Promise.all([shift(ali, s1), shift(admin, s1)])
  await Promise.all([close(ali), close(admin)])
  check('ayni anda alma: kopya yok', await total() + await vaultCount(ali, '/depo 1', 'diamond') === TOTAL)
  say('clear Yonetici'); say('clear Ali minecraft:diamond'); say(`give Ali diamond ${TOTAL}`)
  await sleep(400)
  w = await open(ali, '/depo 1')
  if (inVault(w, 'diamond')) throw new Error('depoda beklenmeyen elmas')
  await shift(ali, fromInv(w, 'diamond'))
  await close(ali)

  console.log('# cevrimdisi oyuncu')
  await quit(ali)
  wa = await open(admin, '/depo ali')
  check('cevrimdisi oyuncu menusu', wa.slots[10] && wa.slots[10].name === 'chest')
  await close(admin)
  wa = await open(admin, '/depo Ali 1')
  await click(admin, fromVault(wa, 'diamond'), 1)
  await click(admin, 60)
  ali = await join('Ali')
  w = await open(ali, '/depo 1')
  check('yonetici aciken giren oyuncu canli icerigi goruyor', inVault(w, 'diamond') === TOTAL / 2, inVault(w, 'diamond'))
  await close(ali)
  await quit(ali)
  wa = await open(admin, '/depo Ali 2') // Ali 1 hala acikken, sahibi yeni cikmisken
  await shift(admin, fromInv(wa, 'diamond'))
  await close(admin)
  check('sahibi ciktiktan sonra baska deposuna gecis', await vaultCount(admin, '/depo Ali 2', 'diamond') === TOTAL / 2 && await count('Yonetici', 'diamond') === 0)
  say('gamemode spectator Yonetici')
  await sleep(400)
  wa = await open(admin, '/depo Ali 2')
  await shift(admin, fromVault(wa, 'diamond'))
  await close(admin)
  say('gamemode survival Yonetici')
  await sleep(300)
  check('izleyici modda salt okunur', await count('Yonetici', 'diamond') === 0)
  check('olmayan oyuncu', await refused(admin, '/depo YokBoyle 1', /bulunamadi/))
  wa = await open(admin, '/depo Ali 2')
  await shift(admin, fromVault(wa, 'diamond'))
  await close(admin)
  wa = await open(admin, '/depo Ali 1')
  await shift(admin, fromInv(wa, 'diamond'))
  await close(admin)

  console.log('# imlecte esya ile cikis')
  ali = await join('Ali')
  w = await open(ali, '/depo 1')
  check('depoda toplam tam', inVault(w, 'diamond') === TOTAL, inVault(w, 'diamond'))
  await click(ali, fromVault(w, 'diamond'), 1)
  await quit(ali)
  ali = await join('Ali')
  let seen = 0
  await until(async () => {
    seen = await count('Ali', 'diamond') + await vaultCount(ali, '/depo 1', 'diamond')
    return seen >= TOTAL
  }, 'imlecteki esyanin geri donmesi', 8000).catch(() => {})
  check('imlecteki esya kaybolmadi / kopyalanmadi', seen === TOTAL, seen)

  console.log('# yenileme')
  const cfg = fs.readFileSync(path.join(DATA, 'config.yml'))
  fs.writeFileSync(path.join(DATA, 'config.yml'), 'veritabani:\n\ttur: [bozuk')
  check('bozuk config reddedildi', !!await ask('depo yenile', /config\.yml hatali/))
  check('eski ayarlar korundu', await refused(ali, '/depo 6', /1 ile 5/))
  fs.writeFileSync(path.join(DATA, 'config.yml'), cfg)
  check('duzelince yenilendi', !!await ask('depo yenile', /yeniden yuklendi/))

  console.log('# sunucu cokmesi (kill -9)')
  const all = async bot => await count('Ali', 'diamond') + await vaultCount(bot, '/depo 1', 'diamond')
  w = await open(ali, '/depo 1')
  while (w.slots.slice(54, 90).some(s => s && s.name === 'diamond')) await shift(ali, fromInv(w, 'diamond'))
  await close(ali)
  say('save-all flush')
  await sleep(1500)
  w = await open(ali, '/depo 1')
  await shift(ali, fromVault(w, 'diamond'))
  await close(ali)
  await sleep(1000)
  await kill()
  await start()
  ali = await join('Ali')
  const inv1 = await count('Ali', 'diamond')
  check('alma sonrasi cokme: esya envanterde, kayip yok', inv1 > 0 && await all(ali) === TOTAL, { inv1, toplam: await all(ali) })
  say('save-all flush')
  await sleep(1500)
  w = await open(ali, '/depo 1')
  while (w.slots.slice(54, 90).some(s => s && s.name === 'diamond')) await shift(ali, fromInv(w, 'diamond'))
  await close(ali)
  await sleep(1000)
  await kill()
  await start()
  ali = await join('Ali')
  check('koyma sonrasi cokme: kopya yok', await count('Ali', 'diamond') === 0 && await all(ali) === TOTAL, await all(ali))

  console.log('# depo acikken /stop')
  w = await open(ali, '/depo 1')
  await click(ali, fromVault(w, 'diamond'), 1)
  await click(ali, 62)
  await click(ali, fromVault(w, 'diamond'), 1) // imlecte kalsin
  await stop()
  await start()
  ali = await join('Ali')
  check('acik depo + imlecte esya ile kapanis: toplam tam', await count('Ali', 'diamond') === TOTAL * 3 / 4 && await all(ali) === TOTAL, await all(ali))

  console.log('# depo acikken olum')
  say('gamerule ' + (minor === 21 && patch >= 11 ? 'keep_inventory' : 'keepInventory') + ' true')
  w = await open(ali, '/depo')
  next = opened(ali)
  await click(ali, 10)
  w = await next
  await shift(ali, fromVault(w, 'diamond'))
  say('kill Ali')
  await sleep(2500)
  check('olum: toplam tam, menu geri acilmadi', !ali.currentWindow && await count('Ali', 'diamond') === TOTAL && await all(ali) === TOTAL, await all(ali))
  w = await open(ali, '/depo 1')
  await shift(ali, fromInv(w, 'diamond'))
  await close(ali)

  console.log('# depo acikken /reload')
  w = await open(ali, '/depo 1')
  await shift(ali, fromVault(w, 'diamond'))
  const reload = await ask('reload confirm', /Reload complete|HERE/, 60000)
  if (reload[0] === 'HERE') console.log('  (bu surumde /reload yok, atlandi)')
  else {
    await sleep(1000)
    check('reload: depo kapandi, toplam tam', !ali.currentWindow && await all(ali) === TOTAL, await all(ali))
  }
  await close(ali)

  console.log('# ozel esyalar')
  w = await open(ali, '/depo 1')
  await shift(ali, fromVault(w, 'diamond_sword'))
  await shift(ali, fromVault(w, 'blue_shulker_box'))
  await close(ali)
  const data = await nbt('Ali')
  check('buyu, isim ve shulker icerigi korundu', /sharpness/.test(data) && /Efsane/.test(data) && /emerald/.test(data), data.slice(0, 400))
  w = await open(ali, '/depo 1')
  while (w.slots.slice(54, 90).some(s => s && s.name === 'diamond')) await shift(ali, fromInv(w, 'diamond'))
  await close(ali)
  await sleep(500)

  if (DB === 'mysql') {
    console.log('# MySQL kesintisi')
    expectErrors = true
    execFileSync('sudo', ['systemctl', 'stop', 'mysql'])
    w = await open(ali, '/depo 1')
    await click(ali, fromVault(w, 'diamond'), 1)
    await click(ali, 62)
    await close(ali)
    const dir = path.join(DATA, 'kurtarma')
    const files = () => fs.existsSync(dir) ? fs.readdirSync(dir).filter(f => f.endsWith('.depo')) : []
    await until(() => files().length > 0, 'kurtarma dosyasi', 40000)
    w = await open(ali, '/depo 1')
    check('kesintide depo calismaya devam ediyor', inVault(w, 'diamond') === TOTAL / 2)
    await click(ali, fromVault(w, 'diamond'), 1)
    await click(ali, 63)
    await stop()
    check('kapanista kurtarma dosyasi yazildi', files().length === 1, files())
    execFileSync('sudo', ['systemctl', 'start', 'mysql'])
    const l = await start()
    check('kurtarma dosyasi geri islendi', /1 depo kurtarma/.test(l) && files().length === 0)
    ali = await join('Ali')
    check('kesinti sonrasi toplam tam', await count('Ali', 'diamond') === TOTAL * 3 / 4 && await all(ali) === TOTAL, await all(ali))
  }

  if (DB === 'mysql') {
    console.log('# ayni MySQL, birden fazla sunucu')
    w = await open(ali, '/depo 1')
    while (w.slots.slice(54, 90).some(s => s && s.name === 'diamond')) await shift(ali, fromInv(w, 'diamond'))
    await close(ali)
    await stop()
    writeConfig(100)
    await start()
    const op = await join('Yonetici')
    check('baska sunucudaki oyuncunun deposu okunuyor', await vaultCount(op, '/depo Ali 1', 'diamond') === TOTAL)
    sql('UPDATE sanaldepo_vaults SET vault = 2 WHERE vault = 1') // "diger sunucu" degistirdi
    wa = await open(op, '/depo Ali 2')
    check('diger sunucunun degisikligi hemen goruluyor', inVault(wa, 'diamond') === TOTAL)
    await shift(op, fromVault(wa, 'diamond'))
    check('baska sunucudaki oyuncunun deposu salt okunur', await count('Yonetici', 'diamond') === 0)
    ali = await join('Ali')
    check('giris gecikmesinde depo acilmiyor', await refused(ali, '/depo 1', /yukleniyor/))
    sql('UPDATE sanaldepo_vaults SET vault = 1 WHERE vault = 2')
    await sleep(5000)
    check('gecikme sonrasi guncel veri yuklendi', !op.currentWindow && await vaultCount(ali, '/depo 1', 'diamond') === TOTAL)
  }

  console.log('# bozuk veri')
  expectErrors = true
  await stop()
  writeConfig()
  const row = "SELECT hex(data) FROM sanaldepo_vaults WHERE vault = 1"
  sql("UPDATE sanaldepo_vaults SET data = x'03DEADBEEF' WHERE vault = 1")
  await start()
  ali = await join('Ali')
  check('bozuk depo kilitlendi', await refused(ali, '/depo 1', /okunamadi/))
  await quit(ali)
  await stop()
  check('bozuk verinin uzerine yazilmadi', sql(row) === '03DEADBEEF', sql(row))

  console.log('# hatali veritabani turu')
  fs.writeFileSync(path.join(DATA, 'config.yml'), 'veritabani:\n  tur: MYQSL\n')
  const bad = await start()
  check('yanlis turde bos veritabani acilmiyor', /tur SQLITE veya MYSQL olmali/.test(bad) && !/ aktif\. Veritabani/.test(bad))
  await stop()
}

function pluginErrors () {
  // Eklentiyle ilgili beklenmeyen hata / istisna satirlari
  return log.slice(logStart).split('\n').filter(l => (/(ERROR|SEVERE)/.test(l) && /sanaldepo/i.test(l)) || /^\s+at org\.jestron\.sanaldepo/.test(l))
}

let cleanErrors = null
const timer = setInterval(() => { if (expectErrors && cleanErrors === null) cleanErrors = pluginErrors() }, 5)

main().then(() => {
  // "Yenileme basarisiz" bozuk config testinin beklenen ciktisi
  const errs = (cleanErrors || []).filter(l => !/Yenileme basarisiz/.test(l))
  check('konsolda beklenmeyen eklenti hatasi yok', errs.length === 0, errs.slice(0, 10))
}).catch(e => {
  failures.push('TEST DURDU: ' + e.message)
  console.log(e.stack)
}).finally(() => {
  clearInterval(timer)
  if (server) server.kill('SIGKILL')
  fs.writeFileSync('sunucu.log', log)
  console.log(`\n${MC} ${DB} ${FORMAT}: ${passed} basarili, ${failures.length} hatali`)
  for (const f of failures) console.log('::error::' + MC + ' ' + DB + ': ' + f)
  if (failures.length) console.log('--- sunucu gunlugu (son) ---\n' + log.split('\n').slice(-120).join('\n'))
  process.exit(failures.length ? 1 : 0)
})
