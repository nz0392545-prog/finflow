<script setup>
import { computed, ref, watch, onMounted, onBeforeUnmount, nextTick } from 'vue'

const props = defineProps({ request: { type: Function, required: true }, demo: Boolean })
const role = ref('finance')
const data = ref(null)
const dialog = ref(null)
const modal = ref('')
const error = ref('')
const toast = ref('')
const pending = ref(false)
const saving = ref(false)
const search = ref('')
const filter = ref('all')
const page = ref(1)
const stage = ref('')
const period = ref('')
const dept = ref(0)
const form = ref({})
const selected = ref(null)
const detail = ref(null)
const note = ref('')
const perPage = 8
let timer
let sequence = 0
const states = { MANAGER:'待初审', FINANCE:'待复核', BOOKED:'已入账', REJECTED:'已驳回', WITHDRAWN:'已撤回' }
const events = { ...states, SUBMIT:'提交申请', MANAGER_OK:'经理通过', BUDGET:'预算调整' }
const colors = { TRAVEL:'#186e65', OFFICE:'#4d7cdf', TRAIN:'#7c64c6', HOTEL:'#eda455', MEAL:'#28ad9f', OTHER:'#99acbf' }
const labels = { create:'发起报销', review:'报销详情', budget:'设置月度预算', check:'预算对账', guide:'演示指南' }
const amount = value => (Number(value) / 100).toLocaleString('zh-CN', { minimumFractionDigits:2, maximumFractionDigits:2 })
const money = value => '¥' + amount(value)
const units = type => type === 'HOTEL' ? '间夜' : type === 'MEAL' ? '人次' : '数量'
const budget = computed(() => data.value?.budget || {})
const claims = computed(() => data.value?.claims || [])
const tabList = computed(() => {
  const tabs = [{ id:'all', title:'全部申请', count:claims.value.length }]
  if (data.value?.manage || data.value?.audit) tabs.push({ id:'me', title:'待我审批',count:claims.value.filter(c => c.can_review).length })
  tabs.push({ id:'flag', title:'需关注', count:claims.value.filter(c => c.flag_note && ['FINANCE','MANAGER'].includes(c.stage)).length })
  if (data.value?.submit && data.value?.summary) tabs.push({ id:'own',title:'我提交的',count:claims.value.filter(c => c.mine).length })
  return tabs
})
const filtered = computed(() => claims.value.filter(c => {
  if (filter.value === 'me' && !c.can_review) return false
  if (filter.value === 'flag' && !(c.flag_note && ['FINANCE','MANAGER'].includes(c.stage))) return false
  if (filter.value === 'own' && !c.mine) return false
  if (stage.value && c.stage !== stage.value) return false
  const str = [c.owner_name,c.purpose,c.invoice_no,data.value.categories[c.category]].join(' ')
  return str.toLowerCase().includes(search.value.trim().toLowerCase())
}))
const pages = computed(() => Math.max(1,Math.ceil(filtered.value.length / perPage)))
const shown = computed(() => filtered.value.slice((page.value - 1) * perPage, page.value * perPage))
watch([search,filter,stage],() => { page.value = 1 })
const deptName = computed(() => data.value?.departments.find(d => String(d.dept_id) === String(data.value.dept))?.name)
const booked = computed(() => claims.value.filter(c => c.stage === 'BOOKED'))
const sum = list => list.reduce((a,c) => a + Number(c.amount),0)
const categoryRows = computed(() => {
  const groups = {}
  booked.value.forEach(c => { groups[c.category] = (groups[c.category] || 0) + Number(c.amount) })
  return Object.keys(groups).map(type => ({ type, value:groups[type] })).sort((a,b) => b.value - a.value)
})
const chart = computed(() => {
  if (!booked.value.length) return '#e8edee'
  let end = 0
  const segments = categoryRows.value.map(({ type,value }) => {
    const start = end
    end += value * 100 / sum(booked.value)
    return colors[type] + ' ' + start + '% ' + end + '%'
  })
  return 'conic-gradient(' + segments.join(',') + ')'
})
const available = computed(() => budget.value.ceiling - budget.value.spent - budget.value.reserved)
const percent = n => budget.value.ceiling ? (n * 100 / budget.value.ceiling).toFixed(1) + '%' : '0%'
const meta = computed(() => data.value?.summary ? [
  ['月度预算',budget.value.ceiling],['已入账',budget.value.spent],['审批占用',budget.value.reserved]
] : [['申请合计',sum(claims.value)],['已入账',sum(booked.value)],['已退回',sum(claims.value.filter(c => ['REJECTED','WITHDRAWN'].includes(c.stage)))]])
const pendingTotal = computed(() => sum(claims.value.filter(c => ['MANAGER','FINANCE'].includes(c.stage))))
const deptView = computed(() => data.value?.manage || data.value?.audit)
function reset() { search.value = ''; filter.value = 'all'; stage.value = ''; page.value = 1 }
function message(e) { return e.response?.data?.message || e.message || '请求失败，请重试' }
function call(path,values,post = false) {
  return props.request(path, Object.fromEntries(Object.entries(values).map(([k,v]) => [k,String(v)])),post,role.value)
}
async function load(clear = false) {
  const id = ++sequence
  error.value = ''
  pending.value = true
  if (clear) { data.value = null; reset() }
  try {
    const result = await call('board',{ period:period.value, dept:dept.value })
    if (id !== sequence) return
    data.value = result
    period.value = result.period
    dept.value = result.dept
    if (page.value > pages.value) page.value = pages.value
  } catch (e) {
    if (id === sequence) error.value = message(e)
  } finally { if (id === sequence) pending.value = false }
}
function changeRole() {
  dept.value = 0
  period.value = ''
  toast.value = ''
  load(true)
}
function changePeriod(value) {
  if (!value) return
  period.value = value
  load(true)
}
function uuid() {
  return Array.from(crypto.getRandomValues(new Uint8Array(16)),v => v.toString(16).padStart(2,'0')).join('')
}
async function open(kind,c) {
  modal.value = kind
  note.value = ''
  error.value = ''
  form.value = {}
  if (kind === 'create') {
    const current = data.value.today
    form.value = { key:uuid(),category:'TRAVEL',purpose:'',invoice:'',amount:'',units:1,
      day:current.startsWith(period.value) || period.value > current.slice(0,7) ? current : period.value + '-01' }
  }
  if (kind === 'check') form.value = { dept:dept.value,period:period.value,revision:budget.value.revision,memo:'' }
  if (kind === 'budget') form.value = { amount:(budget.value.ceiling/100).toFixed(2),memo:'',dept:dept.value,period:period.value,revision:budget.value.revision }
  if (kind === 'review') { selected.value = c; detail.value = null }
  await nextTick()
  dialog.value.showModal()
  if (kind === 'review') {
    try {
      const r = await call('detail',{ id:c.claim_id })
      if (selected.value === c) detail.value = r
    } catch (e) { if(selected.value === c) error.value = message(e) }
  }
}
function close() {
  if(saving.value) return
  dialog.value?.close()
  modal.value = ''
  selected.value = null
  error.value = ''
}
function notify(txt) {
  toast.value = txt
  clearTimeout(timer)
  timer = setTimeout(() => { toast.value = '' },3600)
}
async function save(action) {
  if (saving.value) return
  const kind = modal.value
  const path = { review:'decide', budget:'budget', create:'submit', check:'settle' }[kind]
  const payload = kind === 'review' ? { id:selected.value.claim_id, stage:selected.value.stage, action, memo:note.value } : form.value
  if (kind === 'review' && action !== 'WITHDRAW' && !note.value.trim()) { error.value = '请填写审批意见'; return }
  saving.value = true
  error.value = ''
  try {
    const r = await call(path,payload,true)
    if (kind === 'create') { period.value = payload.day.slice(0,7); reset() }
    saving.value = false
    close()
    notify(kind === 'check' ? '本月已结账，额度已锁定' : kind === 'budget' ? '预算已更新' : kind === 'create' ? (r.replayed ? '已找到原申请，未重复提交' : '已占用预算，等待经理审批') : states[r.stage])
    await load()
  } catch(e) { error.value = message(e) }
  finally { saving.value = false }
}
function exportRows() {
  const table = [['月份','部门','费用日期','申请人','事由','类别','金额（元）','票据号','状态','复核提示','申请编号']]
  for(const c of filtered.value) table.push([period.value,deptName.value,c.expense_day,c.owner_name,c.purpose,data.value.categories[c.category],(c.amount/100).toFixed(2),c.invoice_no,states[c.stage],c.flag_note,c.claim_id])
  const encode = x => '"' + (/^[\s]*[+=@\-\t\r]/.test(x) ? "'" : '') + String(x || '').replace(/"/g,'""') + '"'
  const csv = table.map(row => row.map(encode).join(',')).join('\r\n')
  const a = document.createElement('a')
  a.download = 'FinFlow-' + period.value + '.csv'
  a.href = URL.createObjectURL(new Blob(['\ufeff',csv],{ type:'text/csv;charset=utf-8' }))
  a.click()
  setTimeout(() => URL.revokeObjectURL(a.href),1000)
}
function ping() {
  if (!modal.value && !pending.value) load()
}
onMounted(() => { load(); window.addEventListener('finflow-update',ping) })
onBeforeUnmount(() => {
  sequence++
  clearTimeout(timer)
  window.removeEventListener('finflow-update',ping)
})
</script>

<template>
  <div class="ff">
    <header class="top">
      <div class="shell bar">
        <div class="brand">
          <svg width="32" height="32" viewBox="0 0 32 32" aria-hidden="true"><rect width="32" height="32" rx="9" fill="#066555"/><path fill="#fff" d="M8 7h18l-4 5H8zm0 7h13l-4 5H8zm0 7h8l-4 5H8z"/></svg>
          FinFlow
        </div>
        <span class="caption">财务管理</span>
        <div class="flex" />
        <template v-if="demo">
          <button class="link" @click="open('guide')">演示指南</button>
          <select v-model="role" aria-label="切换演示角色" class="role" :disabled="pending" @change="changeRole">
            <option value="employee">林澄 · 员工</option>
            <option value="manager">陆明 · 部门经理</option>
            <option value="finance">周妍 · 财务复核</option>
          </select>
        </template>
        <b v-else>{{ data?.name }}</b>
      </div>
    </header>
    <main class="shell">
      <div class="heading">
        <h1>费用与预算</h1>
        <span v-if="demo" class="demo">本机演示</span>
        <div class="flex" />
        <div class="actions">
          <select v-if="data" v-model="dept" aria-label="部门" :disabled="pending" @change="load(true)">
            <option v-for="d in data.departments" :key="d.dept_id" :value="d.dept_id">{{ d.name }}</option>
          </select>
          <input type="month" :value="period" min="2000-01" max="2099-12" aria-label="预算月份" :disabled="pending" @change="changePeriod($event.target.value)">
          <button v-if="data?.adjust && !budget.closed_flag" class="primary" @click="open('budget')">{{ budget.revision ? '调整预算' : '设置预算' }}</button>
          <button v-if="data?.submit && !budget.closed_flag" class="primary" @click="open('create')">＋ 发起报销</button>
        </div>
      </div>
      <p v-if="error && !modal" class="err" role="alert">{{ error }} <button @click="changeRole">返回本月</button></p>
      <p v-if="!data && pending" role="status">正在读取账目…</p>
      <template v-if="data">
        <section class="overview">
          <article class="panel money">
            <div class="row">
              <b>{{ data.summary ? '部门可用预算' : '我的在审金额' }}</b>
              <span class="flex" />
              <button v-if="data.summary" class="link" :class="{ attention: !data.reconcile.ok }" @click="open('check')">
                {{ !data.reconcile.ok ? '对账异常' : budget.closed_flag ? '✓ 已结账' : budget.revision ? '✓ 账目一致' : '未设预算' }}　查看对账 ›
              </button>
              <span v-else>{{ data.name }}</span>
            </div>
            <div class="big"><span>¥</span>{{ amount(data.summary ? available : pendingTotal) }}</div>
            <div v-if="data.summary" class="meter" aria-label="月预算使用情况">
              <i :style="{width:percent(budget.spent)}" /><i :style="{width:percent(budget.reserved)}" />
            </div>
            <div v-else class="staffHint">审批通过后计入支出，驳回或撤回后释放额度。</div>
            <div class="figures">
              <div v-for="(m,i) in meta" :key="i"><small><i class="dot" />{{ m[0] }}</small><strong>{{ money(m[1]) }}</strong></div>
            </div>
          </article>
          <article class="panel breakdown">
            <div class="row"><b>{{ deptView ? '部门' : '个人' }}支出构成</b><span class="flex" /><small>仅统计已入账</small></div>
            <div class="chartBody">
              <div class="circle" :style="{background:chart}"><div><strong>{{ booked.length }}</strong><small>笔支出</small></div></div>
              <div class="legend">
                <div v-for="g in categoryRows" :key="g.type" class="row">
                  <i class="dot" :style="{background:colors[g.type]}" />{{ data.categories[g.type] }}
                  <span class="flex" /><b>{{ money(g.value) }}</b>
                </div>
                <small v-if="!categoryRows.length">当月暂无入账记录</small>
              </div>
            </div>
          </article>
        </section>
        <section class="panel list">
          <div class="tools">
            <div class="tabs">
              <button v-for="t in tabList" :key="t.id" :class="{ chosen:filter === t.id }" @click="filter=t.id; stage=''; search=''">{{ t.title }} <span>{{ t.count }}</span></button>
            </div>
            <span class="flex" />
            <div class="actions">
              <input v-model="search" type="search" placeholder="搜索事由、申请人或票据" aria-label="搜索申请">
              <select v-model="stage" aria-label="审批状态"><option value="">全部状态</option><option v-for="(name,key) in states" :key="key" :value="key">{{ name }}</option></select>
              <button title="刷新" aria-label="刷新" :disabled="pending" @click="load()">
                <svg viewBox="0 0 24 24" height="16" width="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M20 11a8 8 0 1 0-2 6M20 4v7h-7" /></svg>
              </button>
              <button :disabled="!filtered.length" title="导出筛选结果为 CSV" @click="exportRows">导出</button>
            </div>
          </div>
          <table class="requests">
            <thead><tr><th>报销事由</th><th>申请人</th><th>费用日期</th><th>费用类别</th><th class="right">金额（元）</th><th>进度</th><th class="right">操作</th></tr></thead>
            <tbody>
              <tr v-for="c in shown" :key="c.claim_id" @click="open('review',c)">
                <td class="reason"><b>{{ c.purpose }}</b><small v-if="c.flag_note" class="attention">{{ c.flag_note }}</small></td>
                <td>{{ c.owner_name }}</td><td>{{ c.expense_day }}</td><td>{{ data.categories[c.category] }}</td>
                <td class="right cost">{{ amount(c.amount) }}</td>
                <td><span class="chip" :class="c.stage">{{ states[c.stage] }}</span></td>
                <td class="right"><button class="link" @click.stop="open('review',c)">{{ c.can_review ? '审批' : '详情' }} ›</button></td>
              </tr>
            </tbody>
          </table>
          <div v-if="!shown.length" class="empty">没有符合条件的申请 <button class="link" @click="reset">清除筛选</button></div>
          <footer class="row">
            <small>共 {{ filtered.length }} 笔　申请金额 {{ money(sum(filtered)) }}</small>
            <span class="flex" /><button :disabled="page<=1" aria-label="上一页" @click="page--">‹</button>
            {{ page }} / {{ pages }}<button :disabled="page>=pages" aria-label="下一页" @click="page++">›</button>
          </footer>
        </section>
        <p v-if="demo" class="foot">仅供学习演示 · 数据由本机内存保存，服务关闭后重置 · 不发生真实支付</p>
      </template>
    </main>
    <div v-if="toast" role="status" class="toast">{{ toast }}</div>
    <dialog ref="dialog" aria-labelledby="ff-dialog-title" @cancel.prevent="close">
      <div class="row title"><h2 id="ff-dialog-title">{{ labels[modal] }}</h2><span class="flex" /><button class="link" aria-label="关闭" :disabled="saving" @click="close">✕</button></div>
      <div class="body">
        <template v-if="modal === 'guide'">
          <p>你可以在右上角切换三个演示身份，三个角色共用同一套模拟账目。</p>
          <ol><li><b>员工 · 林澄</b>　发起一笔本月住宿申请，填入模拟票号 FF123456、金额 980 元、间夜 2。提交后占用 980 元。</li>
            <li><b>部门经理 · 陆明</b>　点击“待我审批”，查看超标提示，填写理由后选择通过或驳回。</li>
            <li><b>财务复核 · 周妍</b>　对初审通过的申请复核入账。打开“查看对账”，核对预算、占用和入账金额。</li>
            <li><b>月结</b>　切换到上个月，打开“查看对账”。核对无误后填写说明并确认月结，查看预算锁定效果。</li>
          </ol>
          <p>一张票据只能占用一次。撤回或驳回后可再次申请。演示请使用虚构信息。</p>
        </template>
        <template v-if="modal === 'create'">
          <form class="fields" @submit.prevent="save()">
            <label class="full">报销事由<input v-model.trim="form.purpose" required maxlength="160" placeholder="如合肥客户调研住宿"></label>
            <label>费用类别<select v-model="form.category"><option v-for="(t,k) in data.categories" :key="k" :value="k">{{ t }}</option></select></label>
            <label>费用日期<input v-model="form.day" required type="date" :max="data.today"></label>
            <label>含税总额（元）<input v-model.trim="form.amount" inputmode="decimal" required placeholder="0.00" maxlength="12"></label>
            <label>{{ units(form.category) }}<input v-model="form.units" type="number" min="1" max="999" required></label>
            <label class="full">票据号码<input v-model.trim="form.invoice" required maxlength="48" placeholder="6 至 32 位字母或数字"></label>
            <div class="hint full">使用 {{ deptName }} {{ form.day?.slice(0,7) }} 的预算。提交后占用额度，由经理初审、财务复核。</div>
            <div class="full end"><button type="button" @click="close">取消</button><button class="primary" :disabled="saving">提交申请</button></div>
          </form>
        </template>
        <form v-if="modal === 'budget'" class="fields" @submit.prevent="save()">
          <div class="hint full">{{ deptName }} · {{ period }}<br>本月已入账与占用合计 {{ money(budget.spent+budget.reserved) }}</div>
          <label class="full">新预算总额（元）<input v-model.trim="form.amount" inputmode="decimal" required maxlength="12"></label>
          <label class="full">调整依据<textarea v-model.trim="form.memo" required maxlength="200" placeholder="请填写预算调整原因" /></label>
          <div class="full end"><button type="button" @click="close">取消</button><button class="primary" :disabled="saving">保存预算</button></div>
        </form>
        <template v-if="modal === 'check'">
          <div class="hint" :class="{attention:!data.reconcile.ok}">{{ deptName }} · {{ period }}　{{ data.reconcile.ok ? '三方核对一致' : '存在差异，请核对流水' }}</div>
          <table class="checks">
            <thead><tr><th>来源</th><th>月度额度</th><th>审批占用</th><th>已入账</th></tr></thead>
            <tbody>
              <tr><td>预算表</td><td>{{ amount(budget.ceiling) }}</td><td>{{ amount(budget.reserved) }}</td><td>{{ amount(budget.spent) }}</td></tr>
              <tr v-for="k in ['journal','claims']" :key="k"><td>{{ k==='journal'?'变动流水':'报销单' }}</td><td>{{ k==='journal'?amount(data.reconcile[k].quota):'—' }}</td><td>{{ amount(data.reconcile[k].held) }}</td><td>{{ amount(data.reconcile[k].used_sum) }}</td></tr>
            </tbody>
          </table>
          <div v-for="c in data.closing" :key="c.stamp" class="event">
            <b>已结账 · {{ c.actor_name }}</b><small>{{ c.stamp?.slice(0,16) }}</small><div>{{ c.memo }}</div>
          </div>
          <template v-if="data.mayClose">
            <p v-if="budget.reserved || !data.reconcile.ok" class="attention">完成所有在审单据并核对差异后才能月结。</p>
            <form v-else class="fields" @submit.prevent="save()">
              <label class="full">月结说明<textarea v-model.trim="form.memo" required maxlength="200" placeholder="填写核对依据。结账后不能追加费用或变更本月预算。" /></label>
              <div class="full end"><button class="primary" :disabled="saving">确认月结并锁定</button></div>
            </form>
          </template>
          <h3>预算调整记录</h3>
          <p v-if="!data.changes.length">暂无预算调整</p>
          <div v-for="(c,i) in data.changes" :key="i" class="event">
            <b>{{ c.actor_name }}　{{ c.delta_limit>0 ? '+' : '' }}{{ amount(c.delta_limit) }} 元</b>
            <small>{{ c.stamp?.slice(0,16) }}</small><div>{{ c.memo }}</div>
          </div>
        </template>
        <template v-if="modal === 'review'">
          <div class="row"><h3>{{ selected.purpose }}</h3><span class="flex" /><span class="chip" :class="selected.stage">{{ states[selected.stage] }}</span></div>
          <div class="big">{{ money(selected.amount) }}</div>
          <p>{{ selected.owner_name }}　{{ selected.expense_day }}　{{ data.categories[selected.category] }} · {{ units(selected.category) }} {{ selected.units }}<br>票据号　{{ selected.invoice_no }}</p>
          <div v-if="selected.flag_note" class="hint attention">需关注 · {{ selected.flag_note }}</div>
          <template v-if="detail">
            <details><summary>制度核对参考（示例）</summary><p v-for="item in detail.checks" :key="item">{{ item }}</p></details>
            <h3>审批记录</h3>
            <div v-for="(e,i) in detail.events" :key="i" class="event">
              <b>{{ events[e.event_type] }} · {{ e.actor_name }}</b><small>{{ e.stamp?.slice(0,16) }}</small>
              <div>{{ e.memo }}</div>
            </div>
            <template v-if="selected.can_review">
              <label>审批意见<textarea v-model.trim="note" maxlength="200" placeholder="请说明通过或驳回的依据" /></label>
              <div class="end">
                <button class="red" :disabled="saving" @click="save('REJECT')">驳回并释放</button>
                <button class="primary" :disabled="saving" @click="save('APPROVE')">{{ selected.stage === 'MANAGER' ? '通过初审' : '确认入账' }}</button>
              </div>
            </template>
            <div v-if="selected.can_withdraw" class="end"><button class="red" :disabled="saving" @click="save('WITHDRAW')">撤回并释放额度</button></div>
          </template>
        </template>
        <p v-if="error" role="alert" class="err">{{ error }}</p>
      </div>
    </dialog>
  </div>
</template>

<style scoped>
.ff{--ink:#182e3a;--mute:#667a85;--line:#e0e7ea;--green:#006955;background:#f4f6f8;color:var(--ink);min-height:100vh;font:14px/1.55 "Segoe UI","Microsoft YaHei",Arial,sans-serif;font-variant-numeric:tabular-nums}
.ff *{box-sizing:border-box}
.shell{width:min(1180px,93%);margin:auto}
.top{background:#fff;border-bottom:1px solid var(--line)}
.bar,.row,.heading,.tools,.actions,.end,.brand,.tabs,footer{display:flex;align-items:center;gap:12px}
.bar{height:68px}
.brand{font-size:22px;letter-spacing:-.75px;font-weight:750;color:#12463d;gap:9px}
.caption{border-left:1px solid var(--line);margin-left:7px;padding-left:17px;color:#4e6470}
.flex{flex:1}
.ff h1,.ff h2,.ff h3,.ff p{margin:0}
.ff h1{font-size:26px;letter-spacing:.25px}
.ff h2{font-size:19px}
.ff h3{font-size:16px;margin:12px 0}
.ff small{display:block;font-size:12.5px;color:var(--mute);font-weight:400}
.heading{padding:30px 0 20px}
.demo,.chip{font-size:12px;border-radius:6px;display:inline-flex;align-items:center;padding:4px 9px;white-space:nowrap;color:#596c7b;background:#edf1f4;font-weight:500}
.demo{background:#e5ebef;color:#526572}
.ff button,.ff select,.ff input,.ff textarea{border:1px solid #d9e1e5;background:#fff;line-height:1.3;font:inherit;font-size:13px;color:inherit;border-radius:8px;min-height:36px;padding:7px 12px;min-width:0;transition:border-color .2s}
.ff select,.ff button,summary{cursor:pointer}
.ff select{padding:7px 8px}
.ff button{font-weight:550;white-space:nowrap}
.ff button:disabled{opacity:.5;cursor:default}
.ff button:not(:disabled):hover{border-color:#14836f;color:#005949}
.ff :focus-visible{outline:2px solid #49a997;outline-offset:2px}
.ff .primary{background:var(--green);color:#fff;border-color:var(--green);padding:8px 17px}
.ff .primary:not(:disabled):hover{color:white;background:#025344}
.ff .red{color:#ad403e;border-color:#ecc6bf}
.ff button.link{background:none;border:none;min-height:24px;color:var(--green);padding:0;font-size:13px}
.ff button.link:hover{text-decoration:underline}
.ff button svg{display:block}
.actions{gap:9px}
.overview{display:grid;grid-template-columns:1.26fr 1fr;gap:18px;margin-bottom:20px}
.panel{background:white;border:1px solid var(--line);border-radius:15px;box-shadow:0 2px 4px #16383f03;min-width:0}
.money,.breakdown{padding:22px 25px}
.money{background:linear-gradient(110deg,#fff 20%,#f2fcf8)}
.big{font-size:34px;line-height:1.2;font-weight:650;letter-spacing:-.9px;margin:12px 0 18px;color:#102f31;overflow-wrap:anywhere}
.big span{font-size:23px;margin-right:5px}
.meter{height:9px;background:#d9eee7;display:flex;border-radius:10px;overflow:hidden}
.meter i,.figures>div:nth-child(2) i{background:#08796a}
.meter i+i,.figures>div:nth-child(3) i{background:#efb165}
.figures{margin-top:21px;display:grid;grid-template-columns:repeat(3,1fr);gap:8px}
.figures strong{display:block;margin-top:4px;font-size:17px;font-weight:600;letter-spacing:-.25px}
.dot{width:8px;height:8px;border-radius:50%;background:#adc9c4;display:inline-block;vertical-align:2px;flex-shrink:0}
.figures .dot{margin-right:6px}
.chartBody{display:flex;gap:clamp(20px,3.2vw,45px);align-items:center;margin:18px 0 0}
.circle{display:grid;place-items:center;width:138px;aspect-ratio:1;border-radius:50%;flex-shrink:0}
.circle div{display:flex;flex-direction:column;align-items:center;justify-content:center;background:white;width:73%;height:73%;border-radius:50%}
.circle strong{font-size:25px;line-height:1.28}
.legend{flex:1}
.legend .row{gap:9px;font-size:13px;margin-bottom:6px}
.legend .row:last-child{margin-bottom:0}
.legend b{font-weight:500}
.staffHint,.foot{color:var(--mute);font-size:13px}
.ff .foot{padding:19px 0 24px;text-align:center}
.tools{padding:14px 21px;flex-wrap:wrap;gap:15px}
.tabs{gap:22px;flex-wrap:wrap}
.ff .tabs button{border:none;background:none;padding:7px 0;position:relative;color:var(--mute);font-size:14px;display:flex;align-items:center;gap:7px}
.ff .tabs .chosen{color:var(--green)}
.chosen:after{content:"";position:absolute;bottom:-14px;left:0;right:0;height:3px;background:#098170;border-radius:9px}
.tabs span{padding:1px 7px;color:#64747f;background:#f2f4f6;border-radius:6px;font-size:12px}
.chosen span{color:#086451;background:#e4f4ee}
.ff input[type=search]{width:202px}
.ff table{width:100%;border-collapse:collapse;line-height:1.45;font-size:13.5px;text-align:left}
.ff th{font-weight:500;color:var(--mute);font-size:12.5px;background:#f7f9fa}
.ff td,.ff th{padding:12px;border-block:1px solid #edf0f2}
.ff td:first-child,.ff th:first-child{padding-left:22px}
.ff td:last-child,.ff th:last-child{padding-right:22px}
.ff .right{text-align:right}
.ff .cost{font-weight:600}
.requests tbody tr{cursor:pointer}
.requests tbody tr:hover{background:#fafdfd}
.requests td.reason{width:29%;overflow-wrap:anywhere}
.reason b{font-weight:500}
.ff .attention{color:#ab581f!important}
.reason .attention{margin-top:4px;font-size:12px}
.chip:before{display:inline-block;content:"";height:6px;width:6px;border-radius:50%;background:currentColor;margin-right:6px}
.BOOKED{color:#006c55;background:#e4f6ed}
.REJECTED{color:#aa3c46;background:#ffefee}
.FINANCE{color:#355fa5;background:#edf2ff}
.MANAGER{color:#94590e;background:#fff5e3}
.ff footer{padding:13px 22px;font-size:13px}
.ff footer button{font-size:18px;line-height:1;padding:3px;min-height:29px;width:29px}
.ff .empty{text-align:center;padding:55px 0;color:var(--mute)}
.ff dialog{border:none;outline:none;border-radius:16px;padding:0;width:min(540px,95vw);max-height:90dvh;overflow:auto;color:inherit;box-shadow:0 24px 75px #0c273733}
.ff dialog::backdrop{background:#13262e66}
.title{border-bottom:1px solid var(--line);padding:17px 23px;position:sticky;top:0;background:white;z-index:1}
.ff .title button.link{font-size:16px;min-width:26px}
.body{padding:20px 24px 25px;overflow-wrap:anywhere}
.body h3:first-child{margin:0}
.body p,.body li{line-height:1.75;margin:10px 0}
.body ol{padding-left:22px}
.body .big{font-size:26px;margin-bottom:8px}
.fields{display:grid;gap:17px;grid-template-columns:1fr 1fr}
.fields>*{min-width:0}
.full{grid-column:1/-1}
.ff label{display:block;font-weight:550;font-size:13.5px}
.ff label input,.ff label select,.ff textarea{margin-top:6px;display:block;width:100%;font-size:14px;font-weight:400}
.ff textarea{height:73px;resize:vertical}
.ff .end{justify-content:flex-end;margin-top:10px}
.hint,.ff .err{padding:12px 15px;background:#ecf6f3;color:#21655c;border-radius:9px;font-size:13px;line-height:1.7}
.hint.attention{background:#fff5e6}
.ff .err{background:#fff1ef;color:#a53132;margin:12px 0}
.ff details{border-block:1px solid var(--line);padding:12px 0;margin:14px 0;font-size:13px}
.ff summary{color:#006955}
.event{border-left:2px solid #a9d3ca;padding:0 0 0 14px;margin-bottom:15px;line-height:1.7;font-size:13px}
.event small{float:right}
.event div{color:#536974}
.ff .checks{text-align:right;font-size:12.5px;margin-top:13px}
.ff .checks th,.ff .checks td{padding:9px 4px}
.ff .checks td:first-child,.ff .checks th:first-child{text-align:left}
.toast{position:fixed;left:50%;top:22px;transform:translateX(-50%);background:#0e473f;color:white;padding:12px 25px;z-index:3000;border-radius:12px;box-shadow:0 12px 30px #0f343433}
@media(max-width:1060px){
  .chartBody{gap:16px}.circle{width:111px}.figures strong{font-size:15px}.money,.breakdown{padding:20px 18px}
  .ff .tools{gap:12px}.tools .flex{display:none}.tools{justify-content:space-between}.chosen:after{bottom:0}
}
@media(max-width:910px){
  .overview{grid-template-columns:1fr 1fr;gap:10px}.figures{gap:3px}.figures strong{font-size:14px}.chartBody{gap:14px}
  .ff .tabs{gap:14px}.tools .actions{width:100%}.ff input[type=search]{width:100%;flex:1}
  .ff td,.ff th{padding:10px 5px}.ff th:first-child,.ff td:first-child{padding-left:12px}.ff td:last-child,.ff th:last-child{padding-right:12px}
  .heading{flex-wrap:wrap}.heading .actions{flex-wrap:wrap}
}
@media(max-width:790px){
  .overview{grid-template-columns:1fr}.shell{width:94%}.caption,.heading .flex{display:none}
  .bar{height:60px;gap:9px}.brand{font-size:18px}.brand svg{width:27px}.bar select{max-width:146px}
  .heading{padding:18px 0 14px}.heading .actions{width:100%;gap:6px}
  .ff h1{font-size:22px}.ff .heading select,.ff .heading input{flex:1;min-height:36px;padding:6px 4px;min-width:94px;font-size:12px}
  .ff .heading .primary{padding:7px 9px;font-size:12px}.ff .tools{padding:12px}.ff .tabs button{font-size:13px;gap:4px}
  .ff .tabs{gap:12px}.ff .bar .link{font-size:12px}.chartBody{gap:9vw}.money,.breakdown{padding:15px 16px}
  .ff .big{font-size:27px}.figures{margin-top:15px}.figures strong{font-size:13.5px;overflow-wrap:anywhere}
  .ff .requests thead{display:none}.requests,.requests tbody{display:block}
  .requests tbody tr{display:grid;grid-template-columns:auto 1fr auto;align-items:center;gap:6px 12px;padding:14px;border-top:1px solid var(--line)}
  .ff .requests td{padding:0;border:none;font-size:12px;color:#657580}
  .ff .requests .reason{grid-column:1/3;font-size:14px;width:100%;color:var(--ink)}
  .ff .requests .cost{grid-column:3;grid-row:1;font-size:14px;color:var(--ink)}
  .ff .requests td:nth-child(3){grid-column:3;grid-row:2;text-align:right}
  .ff .requests td:nth-child(6){grid-column:1/3}.ff .requests td:last-child{grid-column:3}
  .tools .actions{gap:5px}.ff .tools input,.ff .tools select,.ff .tools .actions button{padding:7px;font-size:12px}
  .ff footer{padding:11px;gap:8px}.ff footer small{font-size:11px}.body{padding:15px}
  .ff .body small{float:none}.ff .checks{font-size:11px}.ff .checks th{font-size:11px}
}
</style>
