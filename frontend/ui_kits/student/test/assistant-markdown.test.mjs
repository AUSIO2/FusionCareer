import test from 'node:test'
import assert from 'node:assert/strict'
import { renderAssistantMarkdown as render } from '../src/lib/assistantMarkdown.mjs'

test('renders reply formatting, tables, links and code', () => {
  const html = render('# 建议\n\n- **重点**\n- `技能`\n\n> 引用\n\n| 城市 | 岗位 |\n| --- | --- |\n| 上海 | 编辑 |\n\n```js\nconst x = "<script>"\n```\n\n[岗位](/jobs/123) [来源](https://example.com)')
  for (const tag of ['<h1>', '<ul>', '<strong>', '<code>', '<blockquote>', '<table>', '<pre>']) assert.ok(html.includes(tag), tag)
  assert.ok(html.includes('&lt;script&gt;'))
  assert.ok(html.includes('href="/jobs/123"'))
  assert.ok(html.includes('rel="noopener noreferrer"'))
})

test('untrusted HTML and unsafe URL protocols never become active markup', () => {
  const html = render('<script>alert(1)</script>\n<img src=x onerror=alert(1)>\n\n[x](javascript:alert(1)) [x](data:text/html,test) [x](file:///etc/passwd) [x](//evil.test)')
  assert.ok(!/<script|<img|href="(?:javascript:|data:|file:|\/\/)/i.test(html))
  assert.ok(html.includes('&lt;script&gt;'))
})

test('images require a user click and incomplete streamed fences render safely', () => {
  assert.ok(!render('![作品](https://example.com/pixel.png)').includes('<img'))
  const partial = render('说明\n\n```html\n<img onerror=alert(1)>')
  assert.ok(partial.includes('<pre>'))
  assert.ok(partial.includes('&lt;img'))
  assert.ok(render('说明\n\n```html\n<img onerror=alert(1)>\n```').includes('</pre>'))
})
