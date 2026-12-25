import { expect, test } from 'bun:test'
import { ipKey } from './ipKey.js'

test('one home network counts as one address', () => {
  const home = ipKey('2001:db8:1:2:aaaa:bbbb:cccc:dddd')
  expect(ipKey('2001:0DB8:1:2::1')).toBe(home)
  expect(ipKey('2001:db8:1:3::1')).not.toBe(home)
  expect(ipKey('2001:db8::1')).toBe(ipKey('2001:db8:0:0:5::'))
  expect(ipKey('::1')).toBe(ipKey('::2'))
  expect(ipKey('fe80::1%eth0')).toBe(ipKey('fe80::2'))
  expect(ipKey('::ffff:10.0.0.1')).toBe('10.0.0.1')
  expect(ipKey('10.0.0.2')).toBe('10.0.0.2')
  expect(ipKey('unknown')).toBe('unknown')
})
