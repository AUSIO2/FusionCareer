import MarkdownIt from 'markdown-it'

const markdown = new MarkdownIt({ html: false, breaks: true, linkify: true })
// Replies may contain untrusted URLs. Images are links, avoiding automatic
// requests to third-party tracking URLs while the conversation is rendered.
markdown.validateLink = url => /^(https?:|mailto:)/i.test(url) || /^\/(?!\/)/.test(url) || /^#/.test(url)
markdown.renderer.rules.link_open = (tokens, index, options, env, renderer) => {
  const href = tokens[index].attrGet('href') || ''
  if (/^https?:/i.test(href)) {
    tokens[index].attrSet('target', '_blank')
    tokens[index].attrSet('rel', 'noopener noreferrer')
  }
  return renderer.renderToken(tokens, index, options)
}
markdown.renderer.rules.image = (tokens, index) => {
  const token = tokens[index]
  const href = token.attrGet('src') || ''
  const label = markdown.utils.escapeHtml(token.content || '查看图片')
  if (!markdown.validateLink(href)) return label
  return `<a href="${markdown.utils.escapeHtml(href)}" target="_blank" rel="noopener noreferrer">${label}</a>`
}

export function renderAssistantMarkdown(content) {
  return markdown.render(typeof content === 'string' ? content : '')
}
