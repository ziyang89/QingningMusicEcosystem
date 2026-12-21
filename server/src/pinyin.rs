//! 中文拼音 / 首字母检索键（0.3.6 起）
//!
//! 入库时把标题 / 歌手 / 专辑名转成检索键存进 `tracks.title_py` 等列：
//! `全拼连写 + 空格 + 首字母连写`，例如「周杰伦」→ `zhoujielun zjl`、「晴天」→ `qingtian qt`。
//! 搜索时对检索键做 `LIKE '%term%'` 即可同时命中全拼、拼音前缀/子串与首字母。
//! 非中文字符只保留 ASCII 字母数字并转小写（英文按单词取首字母），其它符号当分隔符丢弃。
use pinyin::ToPinyin;

/// 生成检索键；没有任何可检索字符时返回空串
pub fn search_key(input: &str) -> String {
    let mut full = String::new();
    let mut initials = String::new();
    let mut word_start = true;
    for ch in input.chars() {
        if let Some(py) = ch.to_pinyin() {
            full.push_str(py.plain());
            initials.push_str(py.first_letter());
            word_start = true;
        } else if ch.is_ascii_alphanumeric() {
            let lc = ch.to_ascii_lowercase();
            full.push(lc);
            if word_start {
                initials.push(lc);
            }
            word_start = false;
        } else {
            word_start = true;
        }
    }
    if full.is_empty() {
        return String::new();
    }
    if initials == full {
        full
    } else {
        format!("{full} {initials}")
    }
}

#[cfg(test)]
mod tests {
    use super::search_key;

    #[test]
    fn chinese_full_and_initials() {
        assert_eq!(search_key("周杰伦"), "zhoujielun zjl");
        assert_eq!(search_key("晴天"), "qingtian qt");
        assert_eq!(search_key("这些那些"), "zhexienaxie zxnx");
        assert_eq!(search_key("要去什么地方"), "yaoqushenmedifang yqsmdf");
    }

    #[test]
    fn english_and_mixed() {
        assert_eq!(search_key("Lemon Tree"), "lemontree lt");
        assert_eq!(search_key("Love, Sandy"), "lovesandy ls");
        // 中文 + 英文混排：中文后的英文单词重新取首字母
        assert_eq!(search_key("周杰伦 Jay"), "zhoujielunjay zjlj");
    }

    #[test]
    fn empty_and_symbols() {
        assert_eq!(search_key(""), "");
        assert_eq!(search_key("  ---  "), "");
        assert_eq!(search_key("123"), "123 1");
    }
}
