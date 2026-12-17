/**
 * 文档内容用到的 TipTap 扩展。协同状态的结构和 Markdown 的读写规则都从这份列表来。
 *
 * 必须与 web/src/editor/DocEditor.vue 的扩展列表一致：编辑器里多出来的节点，
 * 这边既转不成 Markdown，也建不出协同状态，Agent 读写时会丢掉。
 */
const StarterKit = require('@tiptap/starter-kit').default
const Image = require('@tiptap/extension-image').default
const TextAlign = require('@tiptap/extension-text-align').default
const { Table, TableKit } = require('@tiptap/extension-table')
const { TaskList, TaskItem } = require('@tiptap/extension-list')

// 表格和任务列表自带的 Markdown 分词规则每次都把剩下的全文按行拆开，大文档的解析是平方级的
// （2 MB 要 40 多秒）。这里只把它们用得到的那一段交过去，规则本身不变，解析结果和原来一样。
const tableTokenizer = Table.config.markdownTokenizer
const renderTable = Table.config.renderMarkdown
const FastTable = Table.extend({
  // 库按列宽给单元格补空格，改一格，整张表每一行的文字都会变，Agent 手里其他行的原文就对不上了。
  // 这里去掉补的空格，每一行的写法只取决于自己的内容。单元格里的连续空白库已经合成一个，不会误删
  renderMarkdown: (node, h) => {
    const rows = renderTable(node, h).replace(/ +(?= \|)/g, '').split('\n')
    if (rows[2]) rows[2] = rows[2].replace(/-+/g, '---') // 第一行是空行，然后是表头、分隔行
    return rows.join('\n')
  },
  markdownTokenizer: {
    ...tableTokenizer,
    // 原来的 start 只看前两行是不是表头和分隔行
    start: (src) => tableTokenizer.start(src.split('\n', 2).join('\n'))
  }
})

const taskListTokenizer = TaskList.config.markdownTokenizer
const FastTaskList = TaskList.extend({
  markdownTokenizer: {
    ...taskListTokenizer,
    tokenize(src, tokens, lexer) {
      // 开头不是任务项，原来的规则也返回空
      if (!/^\s*[-+*]\s+\[[ xX]\]\s/.test(src)) return undefined
      // 列表最晚在第一个顶格、非空、又不是任务项的行结束
      const end = src.search(/\n(?=[^\s\-+*]|[-+*](?![^\S\n]+\[[ xX]\]))/)
      return taskListTokenizer.tokenize.call(this, end < 0 ? src : src.slice(0, end + 1), tokens, lexer)
    }
  }
})

const extensions = [
  // 撤销栈属于各个编辑器自己，服务端不需要
  StarterKit.configure({ undoRedo: false }),
  Image.configure({ inline: false, allowBase64: false }),
  TextAlign.configure({ types: ['heading', 'paragraph'] }),
  TableKit.configure({ table: false }),
  FastTable,
  FastTaskList,
  TaskItem.configure({ nested: true })
]

module.exports = { extensions }
