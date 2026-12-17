const assert = require('assert')
const { TiptapTransformer } = require('@hocuspocus/transformer')
const { getSchema } = require('@tiptap/core')
const { updateYFragment } = require('y-prosemirror')
const Y = require('yjs')
const { extensions, FRAGMENT, documentMarkdown: md, applyEdit, overwrite, ydocFromMarkdown } = require('./index')
const { markdownToNodes } = require('./markdown')

const SOURCE = {
  type: 'doc',
  content: [
    { type: 'heading', attrs: { level: 1, textAlign: 'center' }, content: [{ type: 'text', text: '2026 年第二季度总结' }] },
    { type: 'paragraph', content: [{ type: 'text', text: '本季度整体营收较上季度增长。' }] },
    { type: 'heading', attrs: { level: 2 }, content: [{ type: 'text', text: '区域表现' }] },
    {
      type: 'paragraph',
      content: [
        { type: 'text', text: '华东区表现最好，' },
        { type: 'text', text: '增长 12%', marks: [{ type: 'bold' }] },
        { type: 'text', text: '，主要来自新签约的三家客户。' }
      ]
    },
    {
      type: 'bulletList',
      content: [
        { type: 'listItem', content: [{ type: 'paragraph', content: [{ type: 'text', text: '华北区持平' }] }] },
        { type: 'listItem', content: [{ type: 'paragraph', content: [{ type: 'text', text: '华南区下滑 3%' }] }] }
      ]
    },
    { type: 'image', attrs: { src: 'http://minio/docs/季度图表.png' } },
    { type: 'heading', attrs: { level: 2 }, content: [{ type: 'text', text: '下季度计划' }] }
  ]
}

const fresh = () => TiptapTransformer.toYdoc(structuredClone(SOURCE), FRAGMENT, extensions)
const blockTypes = (doc) => (TiptapTransformer.fromYdoc(doc, FRAGMENT).content || []).map(n => n.type)

// 读：模型看到的就是 markdown，图片出文件名
{
  const doc = fresh()
  assert.strictEqual(md(doc), [
    '# 2026 年第二季度总结',
    '本季度整体营收较上季度增长。',
    '## 区域表现',
    '华东区表现最好，**增长 12%**，主要来自新签约的三家客户。',
    '- 华北区持平\n- 华南区下滑 3%',
    '![季度图表.png](http://minio/docs/季度图表.png)',
    '## 下季度计划'
  ].join('\n\n'))
  assert.strictEqual(blockTypes(doc).length, 7)
}

// 改文字
{
  const doc = fresh()
  assert.deepStrictEqual(applyEdit(doc, '下滑 3%', '小幅回调 3%'), { ok: true, blocks: 1 })
  assert.ok(md(doc).includes('- 华南区小幅回调 3%'))
  assert.ok(md(doc).includes('- 华北区持平'))
}

// 改标题级别：结构就是文本
{
  const doc = fresh()
  assert.ok(applyEdit(doc, '## 区域表现', '### 区域表现').ok)
  assert.ok(md(doc).includes('### 区域表现'))
}

// 段落变列表项
{
  const doc = fresh()
  assert.ok(applyEdit(doc, '本季度整体营收较上季度增长。', '- 本季度整体营收较上季度增长。').ok)
  assert.ok(md(doc).includes('- 本季度整体营收较上季度增长。'))
}

// 插一段：一个节点变两个
{
  const doc = fresh()
  assert.deepStrictEqual(
    applyEdit(doc, '## 下季度计划', '## 风险提示\n\n汇率波动。\n\n## 下季度计划'),
    { ok: true, blocks: 3 }
  )
  assert.strictEqual(blockTypes(doc).length, 9)
  assert.ok(md(doc).endsWith('## 风险提示\n\n汇率波动。\n\n## 下季度计划'))
}

// 改行内标记
{
  const doc = fresh()
  assert.ok(applyEdit(doc, '**增长 12%**', '增长 15%').ok)
  assert.ok(md(doc).includes('华东区表现最好，增长 15%，主要'))
}

// 删整块（delete 走 replacement=''）
{
  const doc = fresh()
  assert.deepStrictEqual(applyEdit(doc, '## 下季度计划', ''), { ok: true, removed: true })
  assert.strictEqual(blockTypes(doc).length, 6)
}

// textAlign 这类模型看不见的属性，改完还在
{
  const doc = fresh()
  applyEdit(doc, '# 2026 年第二季度总结', '# 2026 年上半年总结')
  const heading = TiptapTransformer.fromYdoc(doc, FRAGMENT).content[0]
  assert.strictEqual(heading.attrs.textAlign, 'center')
  assert.strictEqual(heading.attrs.level, 1)
}

// 未命中 / 不唯一 / 图片
{
  assert.match(applyEdit(fresh(), '不存在的文本', 'x').error, /未找到/)
  assert.match(applyEdit(fresh(), '季度', 'x').error, /请包含前后相邻的文字/)
  assert.match(applyEdit(fresh(), '![季度图表.png](http://minio/docs/季度图表.png)', 'x').error,
    /图片节点/)
}

// ---- 原文跨几块 ----

// 标题和下一段一起改
{
  const doc = fresh()
  assert.deepStrictEqual(applyEdit(doc, '## 区域表现\n\n华东区', '## 各区表现\n\n华东区'), { ok: true, blocks: 2 })
  assert.ok(md(doc).includes('## 各区表现\n\n华东区表现最好'))
  assert.strictEqual(blockTypes(doc).length, 7)
}

// 删掉一整节
{
  const doc = fresh()
  const section = '## 区域表现\n\n华东区表现最好，**增长 12%**，主要来自新签约的三家客户。\n\n- 华北区持平\n- 华南区下滑 3%'
  assert.deepStrictEqual(applyEdit(doc, section, ''), { ok: true, removed: true })
  assert.strictEqual(md(doc), [
    '# 2026 年第二季度总结',
    '本季度整体营收较上季度增长。',
    '![季度图表.png](http://minio/docs/季度图表.png)',
    '## 下季度计划'
  ].join('\n\n'))
}

// 重复出现的块，带上相邻的块就能定位
{
  const doc = new Y.Doc()
  Y.applyUpdate(doc, ydocFromMarkdown('## 一\n\n**做了**\n\n- 甲\n\n## 二\n\n**做了**\n\n- 乙'))
  assert.match(applyEdit(doc, '**做了**', '').error, /出现 2 次/)
  assert.deepStrictEqual(applyEdit(doc, '## 二\n\n**做了**', '## 二'), { ok: true, blocks: 1 })
  assert.strictEqual(md(doc), '## 一\n\n**做了**\n\n- 甲\n\n## 二\n\n- 乙')
}

// 别人同时改了范围外的块：两边的改动都在
{
  const server = fresh()
  const client = new Y.Doc()
  Y.applyUpdate(client, Y.encodeStateAsUpdate(server))
  applyEdit(client, '## 下季度计划', '## 下季度安排')
  applyEdit(server, '## 区域表现\n\n华东区', '## 各区表现\n\n华东区')
  Y.applyUpdate(server, Y.encodeStateAsUpdate(client))
  Y.applyUpdate(client, Y.encodeStateAsUpdate(server))
  assert.strictEqual(md(server), md(client))
  assert.ok(md(server).includes('## 各区表现\n\n华东区表现最好'))
  assert.ok(md(server).endsWith('## 下季度安排'))
}

// 图片整块删除是允许的 —— 报错信息一直这么写，但守卫原来挡在删除前面
{
  const doc = fresh()
  const result = applyEdit(doc, '![季度图表.png](http://minio/docs/季度图表.png)', '')
  assert.strictEqual(result.removed, true)
  assert.ok(!md(doc).includes('季度图表'))
}

// 并发：别人改了这一处 → 拒绝；改了别处 → 照常落地
{
  const doc = fresh()
  applyEdit(doc, '华北区持平', '华北区增长 1%')
  assert.match(applyEdit(doc, '华北区持平', 'x').error, /未找到/)
  assert.ok(applyEdit(doc, '下滑 3%', '小幅回调 3%').ok)
}

// ---- 用户和 Agent 同时改同一块 ----

const schema = getSchema(extensions)

/**
 * 两边从同一份文档出发，互相没看到对方的改动时各改各的，再同步，返回合并后的 markdown。
 *
 * @param edit 改编辑器 JSON，相当于用户的编辑；编辑器也是用 updateYFragment 把改动写进协同状态的
 */
function editTogether(markdown, [old, replacement], edit) {
  const server = new Y.Doc()
  Y.applyUpdate(server, ydocFromMarkdown(markdown))
  const client = new Y.Doc()
  Y.applyUpdate(client, Y.encodeStateAsUpdate(server))

  assert.ok(applyEdit(server, old, replacement).ok)
  const json = TiptapTransformer.fromYdoc(client, FRAGMENT)
  edit(json.content)
  updateYFragment(client, client.getXmlFragment(FRAGMENT), schema.nodeFromJSON(json), { mapping: new Map(), isOMark: new Map() })

  Y.applyUpdate(server, Y.encodeStateAsUpdate(client))
  Y.applyUpdate(client, Y.encodeStateAsUpdate(server))
  assert.strictEqual(md(server), md(client))
  return md(server)
}

const PLAN = '项目计划在三月启动，由市场部负责，预算二十万元。'
const text = (value, ...marks) => ({ type: 'text', text: value, marks: marks.map(type => ({ type })) })
const paragraph = (...content) => ({ type: 'paragraph', content })

// 同一段：Agent 改前面，用户在末尾加字
assert.strictEqual(
  editTogether(PLAN, ['三月', '四月'], blocks => { blocks[0].content[0].text += '待审批。' }),
  '项目计划在四月启动，由市场部负责，预算二十万元。待审批。'
)

// 同一段：Agent 改文字，用户给另一个词加粗
assert.strictEqual(
  editTogether(PLAN, ['三月', '四月'], blocks => {
    blocks[0] = paragraph(text('项目计划在三月启动，由'), text('市场部', 'bold'), text('负责，预算二十万元。'))
  }),
  '项目计划在四月启动，由**市场部**负责，预算二十万元。'
)

// 同一段：Agent 改前面，用户按回车分成两段，后半段不会出现两遍
assert.strictEqual(
  editTogether(PLAN, ['三月', '四月'], blocks => {
    blocks.splice(0, 1, paragraph(text('项目计划在三月启动，')), paragraph(text('由市场部负责，预算二十万元。')))
  }),
  '项目计划在四月启动，\n\n由市场部负责，预算二十万元。'
)

// 列表：Agent 删一项，用户改另一项
assert.strictEqual(
  editTogether('- 提供资料\n- 完成设计\n- 共同验收', ['- 提供资料\n', ''], blocks => {
    blocks[0].content[2].content[0].content[0].text += '并签字'
  }),
  '- 完成设计\n- 共同验收并签字'
)

// 表格：两边各改一格
{
  const merged = editTogether('| 名称 | 数量 |\n| --- | --- |\n| 苹果 | 3 |\n| 香蕉 | 5 |', ['苹果 | 3', '苹果 | 6'], blocks => {
    blocks[0].content[2].content[1].content[0].content[0].text = '9'
  })
  assert.match(merged, /苹果\s+\| 6 /)
  assert.match(merged, /香蕉\s+\| 9 /)
}

// ---- 表格、代码块、任务列表里的替换 ----

const RICH = [
  '# 采购清单',
  '| 名称 | 数量 |\n| --- | --- |\n| 苹果 | 3 |\n| 香蕉 | 5 |',
  '```js\nconst total = 8\n\nconsole.log(total)\n```',
  '- [ ] 买菜\n- [ ] 写周报'
].join('\n\n')

const richDoc = () => {
  const doc = new Y.Doc()
  Y.applyUpdate(doc, ydocFromMarkdown(RICH))
  return doc
}

// 一张表格、一个代码块、一个列表各算一块
{
  assert.deepStrictEqual(blockTypes(richDoc()), ['heading', 'table', 'codeBlock', 'taskList'])
}

// 改表格单元格，表格还是表格
{
  const doc = richDoc()
  assert.ok(applyEdit(doc, '| 苹果 | 3 |', '| 苹果 | 6 |').ok)
  assert.deepStrictEqual(blockTypes(doc), ['heading', 'table', 'codeBlock', 'taskList'])
  const table = TiptapTransformer.fromYdoc(doc, FRAGMENT).content[1]
  assert.strictEqual(table.content[1].content[1].content[0].content[0].text, '6')
}

// 照同一次读到的原文逐行填一张表：填了前一行，后一行的原文还对得上
{
  const doc = new Y.Doc()
  Y.applyUpdate(doc, ydocFromMarkdown('| 订单 | 交付日期 |\n| --- | --- |\n| PO-1 |  |\n| PO-2 |  |\n| PO-3 |  |'))
  const rows = md(doc).split('\n').slice(2)
  const dates = ['2026-04-15', '2026-04-08', '2026-04-22']
  rows.forEach((row, i) => assert.ok(applyEdit(doc, row, `| PO-${i + 1} | ${dates[i]} |`).ok))
  const table = TiptapTransformer.fromYdoc(doc, FRAGMENT).content[0]
  assert.deepStrictEqual(table.content.slice(1).map(row => row.content[1].content[0].content[0].text), dates)
}

// 改代码块里的一行，空行和语言标记都保留
{
  const doc = richDoc()
  assert.ok(applyEdit(doc, 'const total = 8', 'const total = 9').ok)
  const code = TiptapTransformer.fromYdoc(doc, FRAGMENT).content[2]
  assert.strictEqual(code.attrs.language, 'js')
  assert.strictEqual(code.content[0].text, 'const total = 9\n\nconsole.log(total)')
}

// 勾选任务
{
  const doc = richDoc()
  assert.ok(applyEdit(doc, '- [ ] 买菜', '- [x] 买菜').ok)
  const list = TiptapTransformer.fromYdoc(doc, FRAGMENT).content[3]
  assert.deepStrictEqual(list.content.map(i => i.attrs.checked), [true, false])
}

// 段落换成表格：一个块变成表格块
{
  const doc = fresh()
  assert.ok(applyEdit(doc, '本季度整体营收较上季度增长。',
    '| 季度 | 营收 |\n| --- | --- |\n| Q2 | 120 |').ok)
  assert.strictEqual(TiptapTransformer.fromYdoc(doc, FRAGMENT).content[1].type, 'table')
}

// 带转义的正文：照读到的原文替换，存下来的是原来的字符
{
  const doc = new Y.Doc()
  Y.applyUpdate(doc, ydocFromMarkdown('引用 \\[Lewis et al. 2020\\]，配置项 max\\_tasks\\_per\\_hour 默认 20'))
  assert.ok(md(doc).includes('\\[Lewis et al. 2020\\]，配置项 max\\_tasks\\_per\\_hour'))
  assert.ok(applyEdit(doc, '\\[Lewis et al. 2020\\]', '\\[arXiv:2005.11401\\]').ok)
  assert.strictEqual(TiptapTransformer.fromYdoc(doc, FRAGMENT).content[0].content[0].text,
    '引用 [arXiv:2005.11401]，配置项 max_tasks_per_hour 默认 20')
}

// 替换文本里的 $& 原样写入
{
  const doc = fresh()
  assert.ok(applyEdit(doc, '华北区持平', '华北区 $& 持平').ok)
  const list = TiptapTransformer.fromYdoc(doc, FRAGMENT).content[4]
  assert.strictEqual(list.content[0].content[0].content[0].text, '华北区 $& 持平')
}

// 不成对的标记按字面文字写入，不报错也不吞字
{
  const doc = fresh()
  assert.ok(applyEdit(doc, '本季度整体营收较上季度增长。', '本季度**营收增长').ok)
  const text = TiptapTransformer.fromYdoc(doc, FRAGMENT).content[1].content.map(n => n.text).join('')
  assert.strictEqual(text, '本季度**营收增长')
}

// ---- markdown 建协同状态 ----

// 转义过的星号是字面上的 *星号*，不会被当成斜体
{
  const doc = new Y.Doc()
  Y.applyUpdate(doc, ydocFromMarkdown('字面上的 \\*星号\\*'))
  assert.strictEqual(TiptapTransformer.fromYdoc(doc, FRAGMENT).content[0].content[0].text, '字面上的 *星号*')
}

// ---- 整篇替换（版本恢复） ----

{
  const doc = fresh()
  const before = md(doc)
  const result = overwrite(doc, '# 旧版标题\n\n| 名称 | 数量 |\n| --- | --- |\n| 苹果 | 3 |')
  assert.deepStrictEqual(result, { ok: true, previous: before })
  assert.deepStrictEqual(blockTypes(doc), ['heading', 'table'])
}

// 打开着的编辑器收到新内容；带着旧状态重连也不会把旧内容带回来
{
  const server = fresh()
  const client = new Y.Doc()
  Y.applyUpdate(client, Y.encodeStateAsUpdate(server))
  overwrite(server, '恢复后的正文')
  Y.applyUpdate(server, Y.encodeStateAsUpdate(client))
  Y.applyUpdate(client, Y.encodeStateAsUpdate(server))
  assert.strictEqual(md(server), '恢复后的正文')
  assert.strictEqual(md(client), '恢复后的正文')
}

// 恢复成空版本：留一个空段落
{
  const doc = fresh()
  overwrite(doc, '')
  assert.deepStrictEqual(blockTypes(doc), ['paragraph'])
}

console.log('applyEdit / documentMarkdown / ydocFromMarkdown / overwrite: 全部断言通过')
