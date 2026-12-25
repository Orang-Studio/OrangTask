import { expect, test } from 'bun:test'
import { assertPublicUrl } from './safeFetch.js'

const PRIVATE = [
  '127.0.0.1', '10.0.0.1', '192.168.1.1', '169.254.169.254', '100.64.0.1', '0.0.0.0', '2130706433', '0x7f.1',
  '[::1]', '[::]', '[::ffff:127.0.0.1]', '[::ffff:7f00:1]', '[::ffff:169.254.169.254]', '[::ffff:10.0.0.1]',
  '[::7f00:1]', '[64:ff9b::7f00:1]', '[2002:7f00:1::]', '[2001::1]', '[2001:db8::1]', '[fc00::1]', '[fd7a:115c:a1e0::1]',
  '[fe80::1]', '[ff02::1]', 'localhost', 'localhost.', 'x.localhost', 'printer.local',
]

test('private addresses are refused in every spelling', async () => {
  for (const host of PRIVATE) {
    expect(await assertPublicUrl(`http://${host}/`).then(() => host, () => 'refused')).toBe('refused')
  }
})

test('public addresses pass', async () => {
  for (const host of ['1.1.1.1', '[2606:4700:4700::1111]', '[2a00:1450:4001::1]']) {
    expect((await assertPublicUrl(`https://${host}/`)).protocol).toBe('https:')
  }
})
