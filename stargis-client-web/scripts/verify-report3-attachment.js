/** 附件归属、目录竞态及上传登记阶段的隔离回归，不访问真实业务数据。 */
/* eslint-disable no-new-func */
const assert = require('assert')
const fs = require('fs')
const compiler = require('vue-template-compiler')
const path = require('path')
const source = compiler.parseComponent(fs.readFileSync(path.join(__dirname, '../src/views/screen/data/modules/AttachmentUploadModal.vue'), 'utf8')).script.content
const names = []
const executable = source.replace(/^import\s+\{([\s\S]*?)\}\s+from\s+['"][^'"]+['"]\r?$/gm, (_, list) => {
  list.split(',').map(name => name.trim()).filter(Boolean).forEach(name => names.push(name))
  return ''
}).replace('export default', 'return')
const api = {
  ATTACHMENT_BIZ_TYPES: [],
formatSize: value => String(value),
  dictToOptions: rows => rows.map(row => ({ value: row.value, label: row.text })),
  resolveExt: value => value.split('.').pop(),
isArchiveFile: name => /\.zip$/.test(name)
}
const component = new Function(...names, executable)(...names.map(name => (...args) => api[name] && api[name](...args)))
function instance () {
  const vm = Object.assign(component.data(), component.methods, {
    $set: (object, key, value) => { object[key] = value },
$emit: () => {},
$refs: {},
    $nextTick: fn => Promise.resolve().then(fn)
  })
  Object.keys(component.computed).forEach(key => Object.defineProperty(vm, key, { get: () => component.computed[key].call(vm) }))
  return vm
}
function deferred () { let finish; const promise = new Promise(resolve => { finish = resolve }); return { promise, resolve: finish } }
let passed = 0
async function test (name, action) { await action(); passed++; console.log('通过 ' + name) }
async function run () {
  await test('切换归属类型后，旧材料清单不能覆盖新清单', async () => {
    const requests = []
    api.queryAllowedAttachmentTypes = () => { const pending = deferred(); requests.push(pending); return pending.promise }
    const vm = instance()
    vm.form.bizType = 'land'
    const first = vm.loadTypes()
    vm.form.bizType = 'facility'
    const second = vm.loadTypes()
    requests[1].resolve({ success: true, result: [{ value: '13', text: '移交文件' }] })
    await second
    requests[0].resolve({ success: true, result: [{ value: '01', text: '宗地材料' }] })
    await first
    assert.strictEqual(vm.typeOptions[0].label, '移交文件')
  })
  await test('同一对象的目录后发先至，旧响应不能覆盖或提前结束加载态', async () => {
    const requests = []
    api.queryAttachmentTree = () => { const pending = deferred(); requests.push(pending); return pending.promise }
    const vm = instance()
    vm.form.bizId = 'A'
    const first = vm.loadTree()
    const second = vm.loadTree()
    requests[0].resolve({ success: true, result: { groups: [], totalFiles: 1 } })
    await first
    assert.strictEqual(vm.treeLoading, true)
    requests[1].resolve({ success: true, result: { groups: [], totalFiles: 2 } })
    await second
    assert.strictEqual(vm.tree.totalFiles, 2)
    assert.strictEqual(vm.treeLoading, false)
  })
  await test('跨归属类型同主键也不能接收旧目录', async () => {
    const pending = deferred()
    api.queryAttachmentTree = () => pending.promise
    const vm = instance()
    vm.form = { bizId: 'A', bizType: 'land' }
    const first = vm.loadTree()
    vm.form.bizType = 'facility'
    vm.invalidateRequests()
    pending.resolve({ success: true, result: { groups: [{ fileType: '01' }] } })
    await first
    assert.deepStrictEqual(vm.tree.groups, [])
  })
  await test('字节上传结束后继续锁定到元数据登记结束，关闭无效', async () => {
    const pending = deferred()
    let payload
    api.saveAttachment = data => { payload = data; return pending.promise }
    const vm = instance()
    vm.visible = true
    vm.form = { bizType: 'process', bizId: 'progress-A' }
    vm.pickedName = '环节A'
    vm.pendingType = '13'
    vm.uploadTarget = { bizType: 'process', bizId: 'progress-A', bizKey: '环节A' }
    vm.loadTree = () => Promise.resolve()
    const saved = vm.handleUploaded({ file: { name: '移交.pdf', size: 3 }, storePath: 'process/attachment/移交.pdf' })
    vm.handleUploadingChange(false)
    assert.strictEqual(vm.busy, true)
    vm.handleVisibilityChange(false)
    assert.strictEqual(vm.visible, true)
    assert.strictEqual(vm.errorMessage, '')
    assert.strictEqual(vm.closeBlocked, true)
    assert.strictEqual(payload.bizId, 'progress-A')
    pending.resolve({ success: true, result: { ...payload, id: 'file-A' } })
    await saved
    assert.strictEqual(vm.busy, false)
    assert.strictEqual(vm.doneCount, 1)
    assert.strictEqual(vm.visibleFilesOf({ fileType: '13', files: [{ ...payload, id: 'file-A' }] }).length, 1)
  })
  await test('解压期间即使外部改变表单，所有文件仍属于起传对象', async () => {
    const extraction = deferred()
    const payloads = []
    api.extractArchive = () => extraction.promise
    api.describeSkipped = () => ''
    api.saveAttachment = async data => { payloads.push(data); return { success: true, result: { ...data, id: 'file-' + payloads.length } } }
    const vm = instance()
    vm.form = { bizType: 'process', bizId: 'progress-A' }
    vm.pendingType = '01'
    vm.unzipArchive = true
    vm.uploadTarget = { bizType: 'process', bizId: 'progress-A', bizKey: '环节A' }
    vm.loadTree = () => Promise.resolve()
    const saved = vm.handleUploaded({ file: { name: '材料.zip' }, storePath: 'a.zip' })
    vm.handleUploadingChange(false)
    assert.strictEqual(vm.busy, true)
    vm.form = { bizType: 'facility', bizId: 'facility-B' }
    extraction.resolve({ success: true, result: { files: [{ fileName: '1.pdf', storePath: '1.pdf' }, { fileName: '2.pdf', storePath: '2.pdf' }] } })
    await saved
    assert.strictEqual(payloads.length, 2)
    assert(payloads.every(data => data.bizType === 'process' && data.bizId === 'progress-A' && data.fileType === '01'))
    assert.strictEqual(vm.busy, false)
  })
  await test('登记失败释放上传锁并保留明确错误', async () => {
    api.saveAttachment = async () => { throw new Error('测试拒绝') }
    const vm = instance()
    vm.pendingType = '01'
    await vm.handleUploaded({ file: { name: '失败.pdf' }, storePath: 'a.pdf' })
    assert.strictEqual(vm.savingCount, 0)
    assert(vm.errorMessage.includes('测试拒绝'))
    assert.strictEqual(vm.doneCount, 0)
  })
  console.log('报告3附件自动回归 ' + passed + ' 项通过')
}
run().catch(error => { console.error(error); process.exitCode = 1 })
