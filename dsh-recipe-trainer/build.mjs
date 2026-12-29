// DSH 只加载一个客户端脚本。同步训练器区块，保留手写的界面与解包逻辑。
import { readFileSync, writeFileSync } from 'node:fs'
const client = new URL('client.mjs', import.meta.url)
const core = readFileSync(new URL('trainer.mjs', import.meta.url), 'utf8').replace(/^export /gm, '').trim()
const text = readFileSync(client, 'utf8')
const block = /\/\/ BEGIN trainer\.mjs[\s\S]*?\/\/ END trainer\.mjs/
if (!block.test(text)) throw Error('缺少训练器区块')
writeFileSync(client, text.replace(block, () => `// BEGIN trainer.mjs\n${core}\n// END trainer.mjs`))
