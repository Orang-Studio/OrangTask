const MARKS = '[\u0300-\u036f]'

// every letter with all its accented forms
const forms = new Map<string, string>()
for (let code = 0xc0; code < 0x2000; code++) {
  const letter = String.fromCharCode(code)
  const base = letter.normalize('NFD')[0].toLowerCase()
  if (base !== letter.toLowerCase()) forms.set(base, (forms.get(base) ?? '') + letter)
}

// postgres pattern that finds a word with or without its accents
export function loosePattern(word: string): string {
  const plain = word.toLowerCase().normalize('NFD').replace(new RegExp(MARKS, 'g'), '')
  return [...plain].map((c) => {
    const variants = forms.get(c)
    return (variants ? `[${c}${variants}]` : /[!-/:-@[-`{-~]/.test(c) ? `\\${c}` : c) + `${MARKS}*`
  }).join('')
}
