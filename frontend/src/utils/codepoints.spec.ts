import { describe, expect, it } from 'vitest'
import { cpLength, punctuationPositions, sliceCp, toCp, toUtf16 } from './codepoints'

describe('码点偏移换算', () => {
  it('把扩展区汉字与 emoji 计为一个码点', () => {
    const text = '甲𠀀乙'
    expect(text.length).toBe(4)
    expect(cpLength(text)).toBe(3)
    expect(sliceCp(text, 1, 2)).toBe('𠀀')
  })

  it('码点与 UTF-16 下标可双向换算', () => {
    const text = 'a𠀀😀中'
    for (let index = 0; index <= cpLength(text); index++) {
      const utf16 = toUtf16(text, index)
      expect(toCp(text, utf16)).toBe(index)
    }
  })

  it('按码点截取中文与 emoji 混合文本', () => {
    const text = '判决⚖️生效😀。'
    expect(sliceCp(text, 0, 2)).toBe('判决')
    expect(sliceCp(text, 2, 4)).toBe('⚖️')
    expect(sliceCp(text, 6, 7)).toBe('😀')
  })

  it('列出标点码点位置作为切割候选', () => {
    expect(punctuationPositions('甲乙。丙丁；戊', '。；')).toEqual([3, 6])
    expect(punctuationPositions('“甲。『𠮷；』乙。”；丙。', '。；')).toEqual([11, 13])
    expect(punctuationPositions('"甲。"乙。', '。')).toEqual([6])
  })
})
