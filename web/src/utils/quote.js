/**
 * 引用：用户在编辑器里选中、随消息一起发出的文字，{ heading, text }，heading 是所在小节的标题，可以是空串。
 *
 * 引用拼在消息末尾，模型收到的和会话记录里存的都是这一段，写法在系统提示词的 <system_rules> 里说明。
 */

export const withQuote = (message, quote) =>
  `${message}\n\n<quote>\nheading: ${quote.heading}\n${quote.text}\n</quote>`

const QUOTED = /^([\s\S]*?)\n\n<quote>\nheading: (.*)\n([\s\S]*)\n<\/quote>$/

/** 把消息拆成用户输入的文字和引用，没有引用时 quote 为 null */
export const splitQuote = (content) => {
  const matched = content.match(QUOTED)
  if (!matched) return { message: content, quote: null }
  const [, message, heading, text] = matched
  return { message, quote: { heading, text } }
}
