/**
 * Java 服务端使用 Unicode 码点偏移，浏览器字符串使用 UTF-16 代码单元。
 * 所有与后端交换的偏移都在这里换算，避免 emoji 与扩展区汉字造成选区错位。
 */

export function cpLength(text: string): number {
  let count = 0
  for (const _ of text) {
    count++
  }
  return count
}

/** UTF-16 下标 → 码点下标 */
export function toCp(text: string, utf16Index: number): number {
  let cp = 0
  let index = 0
  for (const ch of text) {
    if (index >= utf16Index) break
    index += ch.length
    cp++
  }
  return cp
}

/** 码点下标 → UTF-16 下标 */
export function toUtf16(text: string, cpIndex: number): number {
  let cp = 0
  for (let i = 0; i < text.length; ) {
    if (cp >= cpIndex) return i
    const code = text.codePointAt(i) ?? 0
    i += code > 0xffff ? 2 : 1
    cp++
  }
  return text.length
}

/** 按码点切片 */
export function sliceCp(text: string, startCp: number, endCp: number): string {
  return text.slice(toUtf16(text, startCp), toUtf16(text, endCp))
}

/** 列出字符串中指定标点的码点位置，用于切割候选点 */
export function punctuationPositions(text: string, chars: string): number[] {
  const positions: number[] = []
  const closingQuotes: Record<string, string> = { '“': '”', '‘': '’', '「': '」', '『': '』', '"': '"' }
  const openQuotes: string[] = []
  let cp = 0
  for (const ch of text) {
    if (ch === openQuotes.at(-1)) {
      openQuotes.pop()
    } else if (closingQuotes[ch]) {
      openQuotes.push(closingQuotes[ch])
    } else if (openQuotes.length === 0 && chars.includes(ch)) {
      positions.push(cp + 1)
    }
    cp++
  }
  return positions
}
