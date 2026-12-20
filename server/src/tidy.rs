//! 歌曲信息整理（参考 ROOMusic 的 catalog/metadata + ingest 规则）
//!
//! 规则都是保守的：只清理明确的噪声，不猜测不确定的信息：
//! - 空白/全角归一（`NormalizeValue`）
//! - 旧编码修复：UTF-8 被当 Latin-1 读 / GBK、Big5、Shift-JIS 被当 Latin-1 读（`LegacyReadings`）
//! - 格式噪声清理：`[FLAC 24bit 96kHz]`、`320kbps`、`- FLAC` 等（`StripFormatNoise`）
//! - 曲名里的嘉宾：`(feat. XXX)` / `ft. XXX` 拆出并补进艺人署名（`TitleFeaturedArtists / MissingFeaturedArtists`）
//! - 艺人署名：括号外按 `; ； / feat. ft. with 、` 切分、去重、用 ` / ` 连接；Various Artists 等占位统一为「群星」
//! - 专辑：清理格式噪声、识别并剥离 `CD1 / Disc 2 / Disc 1 of 2` 碟号标记
//! - 文件名推断：`01 歌名`、`1-03 歌名`、`0103 歌名`、`Track 07`、`歌手 - 歌名`（`inferFilenameNumbers`）
//! - 目录名推断：`歌手 - 专辑 (年份)`、`[年份] 专辑`、`[EAC][日期][编号][歌手][专辑]` 等（`parseFolderMetadata`）

use std::sync::LazyLock;

use encoding_rs::{BIG5, GBK, SHIFT_JIS};
use regex::Regex;

/// 标签文本规范化：全角 ASCII → 半角、全角空格 → 空格、控制字符 → 空格、折叠连续空白
pub fn normalize_value(v: &str) -> String {
    let mut out = String::with_capacity(v.len());
    for c in v.chars() {
        match c {
            '\u{3000}' => out.push(' '),
            '\u{FF01}'..='\u{FF5E}' => {
                if let Some(m) = char::from_u32(c as u32 - 0xFEE0) {
                    out.push(m);
                } else {
                    out.push(c);
                }
            }
            c if c.is_control() => out.push(' '),
            c => out.push(c),
        }
    }
    out.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// 比较用的折叠键：规范化 + 小写 + 去掉空白/标点/符号（用于匹配在线结果）
pub fn fold_key(v: &str) -> String {
    normalize_value(v)
        .to_lowercase()
        .chars()
        .filter(|c| !c.is_whitespace() && !c.is_ascii_punctuation() && !is_cjk_punct(*c))
        .collect()
}

fn is_cjk_punct(c: char) -> bool {
    matches!(c, '，' | '。' | '、' | '；' | '：' | '？' | '！' | '（' | '）' | '【' | '】' | '《' | '》' | '「' | '」' | '『' | '』' | '～' | '·' | '—' | '…' | '“' | '”' | '‘' | '’')
}

fn is_cjk(c: char) -> bool {
    matches!(c as u32, 0x3040..=0x30FF | 0x3400..=0x4DBF | 0x4E00..=0x9FFF | 0xF900..=0xFAFF | 0xAC00..=0xD7AF)
}

/// 含 ASCII 字母、只夹一两个重音/标点字符的西文标签（如 Café、Björk、Motörhead）不算乱码
fn looks_western(raw: &str) -> bool {
    let mut has_ascii_letter = false;
    let mut high_run = 0usize;
    for c in raw.chars() {
        if c.is_ascii() {
            if c.is_ascii_alphabetic() {
                has_ascii_letter = true;
            }
            high_run = 0;
            continue;
        }
        if (c as u32) > 0xFF {
            return false;
        }
        high_run += 1;
        if high_run > 2 || !(c.is_alphabetic() || c.is_ascii_punctuation() || is_cjk_punct(c)) {
            return false;
        }
    }
    has_ascii_letter
}

/// 旧编码修复：把被错误解码成 Latin-1 的 UTF-8 / GBK / Big5 / Shift-JIS 字节还原回中文
pub fn repair_encoding(raw: &str) -> Option<String> {
    if raw.is_ascii() || raw.chars().any(is_cjk) {
        return None;
    }
    if !raw.chars().all(|c| (c as u32) <= 0xFF) {
        return None;
    }
    // 至少有一个 0x80 以上字节，且看起来不像西文
    if !raw.chars().any(|c| (c as u32) >= 0x80) || looks_western(raw) {
        return None;
    }
    let bytes: Vec<u8> = raw.chars().map(|c| c as u8).collect();
    // ① UTF-8 字节被当 Latin-1/CP1252 读
    if let Ok(s) = std::str::from_utf8(&bytes) {
        if s.chars().any(is_cjk) && !s.chars().any(|c| c.is_control() && c != '\t') {
            return Some(s.to_string());
        }
    }
    // ② GBK / Big5 / Shift-JIS 被当 Latin-1 读：解码后必须含中日韩字符且能无损回写
    for enc in [GBK, BIG5, SHIFT_JIS] {
        let (cow, _, had_err) = enc.decode(&bytes);
        if had_err {
            continue;
        }
        if !cow.chars().any(is_cjk) || cow.chars().any(|c| c.is_control() && c != '\t') {
            continue;
        }
        let (back, _, enc_err) = enc.encode(&cow);
        if !enc_err && back.as_ref() == bytes.as_slice() {
            return Some(cow.into_owned());
        }
    }
    None
}

// ---------------------------------------------------------------- 格式噪声

const FMT_WORD: &str = r"(?:flac|mp3|alac|wav|ape|aac|ogg|opus|dsd|dsf|dff|m4a|wavpack|hi-?res|web-?dl|cd-?rip|lossless|无损|高音质|高品质)";
const FMT_RATE: &str = r"(?:\d+\s*kbps|(?:16|24|32)\s*bit|(?:16|24|32)\s*-\s*(?:44(?:\.1)?|48|88(?:\.2)?|96|176(?:\.4)?|192)|(?:[0-9]+\s*bit[ -]+)?[0-9]+(?:\.[0-9]+)?\s*khz)";
const FMT_TOKEN: &str = r"(?:[0-9]+\s*bit|[0-9]+\s*khz|[0-9]+\s*kbps|flac|mp3|alac|wav|ape|aac|ogg|opus|dsd|dsf|dff|m4a|wavpack|hi-?res|web-?dl|cd-?rip|lossless|无损|高音质|高品质)";
const FMT_SEP: &str = r"[\s/,_\-]+";

static RE_BRACKET_FMT: LazyLock<Regex> = LazyLock::new(|| {
    let pat = format!(
        r"(?i)[\[\(（【]\s*{w}(?:{s}{t})*\s*[\]\)）】]",
        w = format!("(?:{FMT_RATE}|{FMT_WORD})"),
        s = FMT_SEP,
        t = FMT_TOKEN
    );
    Regex::new(&pat).unwrap()
});

static RE_PLAIN_FMT: LazyLock<Regex> = LazyLock::new(|| {
    // 独立的一串格式 token（两个以上，或任意码率/位深/采样率）或行首/行尾的单个格式词
    let multi = format!(r"(?i)(?:^|\s+)(?:-\s+)?(?:{w})(?:{s}(?:{w}))+(?:$|\s+)", w = FMT_TOKEN, s = FMT_SEP);
    let rate = format!(r"(?i)(?:^|\s+)(?:-\s+)?{r}(?:$|\s+)", r = FMT_RATE);
    // 边缘规则只认带分隔符的前后缀（`歌名 - FLAC`、`- FLAC 歌名`）或末尾裸格式词（`歌名 FLAC`）；
    // 不剥离开头的裸格式词，避免把「ALAC Sample」这类正常曲名削成「Sample」
    let edge = format!(r"(?i)(?:^|\s+)-\s*{word}\s+|\s+-\s*{word}\s*$|\s+{word}\s*$", word = FMT_WORD);
    Regex::new(&format!("(?:{multi})|(?:{rate})|(?:{edge})")).unwrap()
});

/// 清除独立的格式、介质、码率标记，保留标题内部文字和版本说明（ROOMusic `StripFormatNoise`）
pub fn strip_format_noise(raw: &str) -> String {
    let original = normalize_value(raw);
    let mut v = original.clone();
    for _ in 0..4 {
        let next = RE_PLAIN_FMT.replace_all(&v, " ").to_string();
        let next = RE_BRACKET_FMT.replace_all(&next, " ").to_string();
        let next = normalize_value(&next);
        if next == v {
            break;
        }
        v = next;
    }
    if v == original {
        return original;
    }
    let trimmed = v.trim_end_matches(" -").trim().to_string();
    normalize_value(&trimmed)
}

// ---------------------------------------------------------------- 曲名

static RE_TITLE_NUM: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"^\s*\d{1,2}\s*(?:[.、]\s*|[-–—]\s+)").unwrap());
static RE_TITLE_BRACKET_NOISE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?i)[\[\(（【]\s*(?:无损|高音质|高品质|hi-?res|hq|sq|mv|官方正式版|官方版|正式版|完整版|正版|高清|免费|下载|试听|铃声)\s*[\]\)）】]").unwrap()
});

/// 去掉曲名开头的曲目编号（`01. 歌名` / `01 - 歌名` / `01、歌名`）
pub fn strip_title_number(raw: &str) -> String {
    let v = normalize_value(raw);
    RE_TITLE_NUM.replace(&v, "").trim().to_string()
}

const FEATURE_MARKER: &str = r"(?i)(?:feat\.?|ft\.?|featuring)[\s\u{00A0}]+";

/// 按出现次序取曲名明示的嘉宾：括号内 `(feat. A)` / `（Feat. A & B）` 与正文 `歌名 feat. A`（ROOMusic `TitleFeaturedArtists`）
pub fn title_featured_artists(title: &str) -> Vec<String> {
    let mut names: Vec<String> = Vec::new();
    let mut add = |raw: &str| {
        // 嘉宾名单里常见 `A & B` / `A and B`，按连接词拆开；主艺人署名不拆 `&`（保留 Simon & Garfunkel 这类名字）
        for piece in raw.split(['&', '＆']) {
            for n in canonical_artists(piece) {
                for sub in n.split(" and ") {
                    let sub = normalize_value(sub);
                    if !sub.is_empty() && !names.contains(&sub) {
                        names.push(sub);
                    }
                }
            }
        }
    };
    let is_marker = |seg: &str| -> Option<usize> {
        let re = Regex::new(&format!("^{FEATURE_MARKER}")).unwrap();
        re.find(seg).map(|m| m.end())
    };
    let inline_re = Regex::new(&format!(r"[\s\u{{00A0}}]+{FEATURE_MARKER}")).unwrap();
    let inline = |raw: &str, add: &mut dyn FnMut(&str)| {
        let mut start: Option<usize> = None;
        for m in inline_re.find_iter(raw) {
            if let Some(s) = start {
                add(&raw[s..m.start()]);
            }
            start = Some(m.end());
        }
        if let Some(s) = start {
            add(&raw[s..]);
        }
    };
    // 逐段扫描括号（半角/全角）
    let chars: Vec<(usize, char)> = title.char_indices().collect();
    let mut start = 0usize;
    let mut closing: Vec<char> = Vec::new();
    let mut seg_start = 0usize;
    for (idx, &(bi, r)) in chars.iter().enumerate() {
        let _ = idx;
        let close = match r {
            '(' => Some(')'),
            '[' => Some(']'),
            '（' => Some('）'),
            '【' => Some('】'),
            _ => None,
        };
        if let Some(c) = close {
            if closing.is_empty() {
                inline(&title[start..bi], &mut add);
                seg_start = bi + r.len_utf8();
            }
            closing.push(c);
        } else if !closing.is_empty() && Some(r) == closing.last().copied() {
            closing.pop();
            if closing.is_empty() {
                let group = &title[seg_start..bi];
                if let Some(off) = is_marker(group) {
                    add(&group[off..]);
                }
                start = bi + r.len_utf8();
            }
        }
    }
    if closing.is_empty() {
        inline(&title[start..], &mut add);
    }
    names
}

/// 清理曲名：去首尾空白、编号前缀、格式噪声与常见括号噪声（保留 Live/Remix/版 等版本说明）
pub fn clean_title(raw: &str) -> String {
    let v = strip_title_number(&normalize_value(raw));
    let v = strip_format_noise(&v);
    let v = RE_TITLE_BRACKET_NOISE.replace_all(&v, " ").to_string();
    normalize_value(&v)
}

// ---------------------------------------------------------------- 艺人

const COMPILATION_PLACEHOLDERS: &[&str] = &[
    "various", "various artists", "various artist", "v.a.", "v.a", "va", "v/a", "compilation",
    "various composers", "various recording", "various recordings", "various soundtrack",
    "multiple artists", "diverse artists", "artisti vari", "artistes divers", "artistas variados",
    "blandade artister", "verschillende artiesten",
    "群星", "羣星", "华语群星", "華語群星", "多位艺人", "多位藝人", "多位艺术家", "多位藝術家",
    "オムニバス", "ヴァリアス・アーティスト", "various artist(s)",
];

/// 合辑占位艺人 → 「群星」
pub fn is_compilation_placeholder(raw: &str) -> bool {
    let k = fold_key(raw);
    COMPILATION_PLACEHOLDERS.iter().any(|p| fold_key(p) == k)
}

/// 艺人署名：括号外按明确分隔符切段（`; ； / feat. ft. with 、` 与换行），按原写法去重，用 ` / ` 连接
pub fn canonical_artists(raw: &str) -> Vec<String> {
    let cleaned: String = raw
        .chars()
        .map(|c| if c.is_control() { ' ' } else { c })
        .collect();
    let rules = [";", "；", " / ", " feat. ", " ft. ", " with ", "、"];
    let mut out: Vec<String> = Vec::new();
    let bytes = cleaned.as_bytes();
    let mut start = 0usize;
    let mut depth = 0i32;
    let mut i = 0usize;
    while i < bytes.len() {
        if !cleaned.is_char_boundary(i) {
            i += 1;
            continue;
        }
        let ch = cleaned[i..].chars().next().unwrap();
        match ch {
            '(' | '（' => depth += 1,
            ')' | '）' => depth = (depth - 1).max(0),
            _ => {}
        }
        let mut sep_len = 0usize;
        if depth == 0 {
            if ch == '\n' || ch == '\r' {
                sep_len = ch.len_utf8();
            } else {
                for rule in rules {
                    if cleaned[i..].starts_with(rule) {
                        sep_len = rule.len();
                        break;
                    }
                }
            }
        }
        if sep_len > 0 {
            let part = normalize_value(&cleaned[start..i]);
            let part = trim_separators(&part);
            if !part.is_empty() && !out.contains(&part) {
                out.push(part);
            }
            i += sep_len;
            start = i;
            continue;
        }
        i += ch.len_utf8();
    }
    if start <= cleaned.len() {
        let part = normalize_value(&cleaned[start..]);
        let part = trim_separators(&part);
        if !part.is_empty() && !out.contains(&part) {
            out.push(part);
        }
    }
    // 单个署名如果本身就是合辑占位（如 "Various Artists"），保留原名，由 clean_artist 统一成「群星」
    out
}

fn trim_separators(s: &str) -> String {
    s.trim().trim_matches(|c: char| matches!(c, ';' | '；' | '/' | '、' | ',' | '，' | '&' | '-' | '–' | '—' | ' ')).trim().to_string()
}

/// 规范化艺人署名：乱码修复、格式噪声清理、占位统一「群星」、多值拆分并以 ` / ` 连接
pub fn clean_artist(raw: &str) -> String {
    let fixed = repair_encoding(raw).unwrap_or_else(|| raw.to_string());
    let v = normalize_value(&fixed);
    let v = strip_format_noise(&v);
    if v.is_empty() {
        return String::new();
    }
    if is_compilation_placeholder(&v) {
        return "群星".to_string();
    }
    canonical_artists(&v).join(" / ")
}

/// 名字自带分隔符、但不应被拆开的乐队 / 艺人（整段命中或作为前缀时保留完整）
const ARTIST_SPLIT_KEEP: &[&str] = &[
    "AC/DC", "Tyler, The Creator", "Bob Marley & The Wailers", "Earth, Wind & Fire",
    "Simon & Garfunkel", "Hall & Oates", "Mumford & Sons", "Above & Beyond", "Chase & Status",
    "Dimitri Vegas & Like Mike", "W&W", "Crosby, Stills, Nash & Young", "Brooks & Dunn",
    "Guns N' Roses", "Tegan and Sara", "Florence + the Machine", "Dan + Shay", "nobodyknows+",
];

fn artist_keep_placeholder(key: &str) -> bool {
    matches!(key, "未知歌手" | "未知艺术家" | "未知" | "unknown" | "unknownartist")
}

/// 找第一个不在括号内的分隔符（字节区间）
fn find_artist_sep(s: &str) -> Option<(usize, usize)> {
    let mut depth = 0i32;
    for (i, ch) in s.char_indices() {
        match ch {
            '(' | '（' | '[' | '【' => depth += 1,
            ')' | '）' | ']' | '】' => depth = (depth - 1).max(0),
            _ if depth == 0 && matches!(ch, '/' | '／' | '×' | '✕' | '&' | '＆' | '、' | ';' | '；' | ',' | '，') => {
                return Some((i, i + ch.len_utf8()));
            }
            _ => {}
        }
    }
    None
}

fn push_artist_name(out: &mut Vec<String>, name: &str) {
    let n = normalize_value(name);
    let n = trim_separators(&n);
    if !n.is_empty() && !out.iter().any(|x| x.eq_ignore_ascii_case(&n)) {
        out.push(n);
    }
}

fn split_artist_piece(piece: &str, out: &mut Vec<String>) {
    let t = piece.trim();
    if t.is_empty() {
        return;
    }
    let key = fold_key(t);
    if key.is_empty() {
        return;
    }
    if is_compilation_placeholder(t) {
        push_artist_name(out, "群星");
        return;
    }
    if artist_keep_placeholder(&key) {
        push_artist_name(out, t);
        return;
    }
    // 整段在白名单里 → 保留（如 AC/DC、Tyler, The Creator）
    for keep in ARTIST_SPLIT_KEEP {
        let kk = fold_key(keep);
        if kk == key {
            push_artist_name(out, t);
            return;
        }
    }
    // 以白名单名字开头且后面还跟着分隔符（如 "Tyler, The Creator & Kali Uchis"）→ 先取出白名单名字，剩余部分继续拆
    for keep in ARTIST_SPLIT_KEEP {
        let kl = keep.len();
        if t.len() > kl && t.is_char_boundary(kl) && t[..kl].eq_ignore_ascii_case(keep) {
            let rest = &t[kl..];
            if rest.starts_with(|c: char| c.is_whitespace() || matches!(c, '/' | '／' | '×' | '✕' | '&' | '＆' | '、' | ';' | '；' | ',' | '，')) {
                push_artist_name(out, &t[..kl]);
                split_artist_piece(rest.trim_start_matches(|c: char| c.is_whitespace() || matches!(c, '/' | '／' | '×' | '✕' | '&' | '＆' | '、' | ';' | '；' | ',' | '，')), out);
                return;
            }
        }
    }
    match find_artist_sep(t) {
        Some((a, b)) => {
            split_artist_piece(&t[..a], out);
            split_artist_piece(&t[b..], out);
        }
        None => push_artist_name(out, t),
    }
}

/// 把艺术家署名拆成多位独立艺术家（用于建立「曲目 ↔ 艺术家」多对多关联；歌曲行/播放页仍显示原始 artist_name）。
///
/// 「默认拆、白名单保护」：
/// - 先按 `feat. / ft. / featuring / with`（两侧带空格）拆出主艺人与客串；
/// - 再按不在括号内的 `/ ／ × ✕ & ＆ 、 ; ； , ，` 递归拆开（括号里的 `SawanoHiroyuki[nZk]`、`IVE (아이브)` 不动）；
/// - 整段或前缀命中 [`ARTIST_SPLIT_KEEP`]（AC/DC、Tyler, The Creator、Bob Marley & The Wailers…）→ 保留完整；
/// - 合辑占位（Various Artists…）→「群星」，未知占位（未知歌手…）→ 原样保留；
/// - 每段做空白归一、去首尾分隔符，按原写法忽略大小写去重、保序；拆完为空时回退原串。
pub fn split_artists(raw: &str) -> Vec<String> {
    let fixed = repair_encoding(raw).unwrap_or_else(|| raw.to_string());
    let v = normalize_value(&fixed);
    let s = v.trim();
    if s.is_empty() {
        return Vec::new();
    }
    static RE_FEAT_SPLIT: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)[\s\u{00A0}]+(?:feat\.?|ft\.?|featuring|with)[\s\u{00A0}]+").unwrap());
    let mut out: Vec<String> = Vec::new();
    let mut last = 0usize;
    for m in RE_FEAT_SPLIT.find_iter(s) {
        split_artist_piece(&s[last..m.start()], &mut out);
        last = m.end();
    }
    split_artist_piece(&s[last..], &mut out);
    if out.is_empty() {
        vec![s.to_string()]
    } else {
        out
    }
}

/// 曲名里已有的嘉宾，艺人署名里还没有的（按原顺序；逗号/& 写法也视为已有）
pub fn missing_featured(artist: &str, guests: &[String]) -> Vec<String> {
    let existing: Vec<String> = canonical_artists(artist)
        .iter()
        .flat_map(|n| {
            let mut v = vec![fold_key(n)];
            for part in n.split([',', '，', '&', '＆']) {
                if !part.trim().is_empty() {
                    v.push(fold_key(part));
                }
            }
            v
        })
        .filter(|s| !s.is_empty())
        .collect();
    guests
        .iter()
        .filter(|g| {
            let k = fold_key(g);
            !k.is_empty() && !existing.iter().any(|e| *e == k)
        })
        .cloned()
        .collect()
}

/// 把曲名里的嘉宾补进艺人署名：`base feat. A / B`（ROOMusic `titleFeaturedCredit`）
pub fn apply_featured(artist: &str, title: &str) -> String {
    if artist.is_empty() || title.is_empty() {
        return artist.to_string();
    }
    let guests = title_featured_artists(title);
    if guests.is_empty() {
        return artist.to_string();
    }
    let missing = missing_featured(artist, &guests);
    if missing.is_empty() {
        artist.to_string()
    } else {
        format!("{artist} feat. {}", missing.join(" / "))
    }
}

// ---------------------------------------------------------------- 专辑与碟号

static RE_DISC_MARKER: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?i)(?:^|[^0-9A-Za-z_])((?:[\(\[\{<]\s*)?(?:disc|disk|cd)[\s_.\-]*(?:\(\s*)?([0-9]{1,3}|[A-Za-z]+)(\s*(?:of|/)\s*[0-9]{1,3})?(\s*\))?(\s*[\)\]\}>])?)(?:$|[^0-9A-Za-z_])").unwrap()
});
static RE_ROMAN_DISC: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?i)^(xc|xl|l?x{0,3})(ix|iv|v?i{0,3})$").unwrap());
static RE_BONUS_SUFFIX: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?i)^[\(\[（【]?\s*(?:bonus|extra|special|特典|初回特典|附赠|附录|赠品|おまけ)").unwrap()
});

fn parse_disc_number(text: &str) -> Option<u32> {
    let t = text.trim();
    if let Ok(n) = t.parse::<u32>() {
        return Some(n);
    }
    let lower = t.to_lowercase();
    const WORDS: &[&str] = &[
        "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty",
    ];
    if let Some(i) = WORDS.iter().position(|w| *w == lower) {
        return Some(i as u32 + 1);
    }
    if lower.is_empty() || !RE_ROMAN_DISC.is_match(&lower) {
        return None;
    }
    let mut total = 0u32;
    let mut prev = 0u32;
    for b in lower.bytes().rev() {
        let v = match b {
            b'i' => 1,
            b'v' => 5,
            b'x' => 10,
            b'l' => 50,
            b'c' => 100,
            _ => return None,
        };
        if v < prev {
            total = total.saturating_sub(v);
        } else {
            total += v;
        }
        prev = v;
    }
    Some(total)
}

fn trim_disc_remainder(text: &str) -> String {
    let mut cur = text.to_string();
    loop {
        let mut t = cur
            .trim_matches(|c: char| c.is_whitespace() || matches!(c, '-' | '_' | '.' | ',' | ':' | ';' | '~' | '·' | '–' | '—'))
            .to_string();
        for (open, close) in [('(', ')'), ('[', ']'), ('{', '}'), ('<', '>')] {
            let o = t.matches(open).count();
            let c = t.matches(close).count();
            if o > c {
                let v = t.trim_matches(open).to_string();
                t = v.trim().to_string();
            } else if c > o {
                let v = t.trim_matches(close).to_string();
                t = v.trim().to_string();
            }
        }
        if t == cur {
            return t;
        }
        cur = t;
    }
}

/// 识别并剥离专辑名里的碟号标记（`CD1`、`Disc 2`、`Disc 1 of 2`、`[CD II]`）
/// 返回 (清理后的专辑名, 碟号)；只有标记不是全部内容时才剥离。
pub fn strip_album_disc_marker(album: &str) -> (String, Option<u32>) {
    let name = normalize_value(album);
    let mut offset = 0usize;
    // 从左到右找第一个有效碟号（无效编号文字里可能还藏着下一处标记）
    loop {
        if offset >= name.len() {
            return (name, None);
        }
        let Some(m) = RE_DISC_MARKER.captures_at(&name, offset) else {
            return (name, None);
        };
        let whole = m.get(1).unwrap();
        let num_txt = m.get(2).map(|x| x.as_str()).unwrap_or("");
        let kw_end = m.get(0).unwrap().end() - (whole.end() - m.get(0).unwrap().start());
        let _ = kw_end;
        if let Some(n) = parse_disc_number(num_txt) {
            if (1..=99).contains(&n) {
                let prefix = trim_disc_remainder(&name[..whole.start()]);
                let suffix = trim_disc_remainder(&name[whole.end()..]);
                let stripped = if prefix.is_empty() {
                    suffix.clone()
                } else if suffix.is_empty() {
                    prefix.clone()
                } else {
                    format!("{prefix} {suffix}")
                };
                let stripped = normalize_value(&stripped);
                if stripped.is_empty() {
                    return (name, None);
                }
                // 只剩「bonus / 特典」之类的碟名时不再剥离，保留原专辑名
                if RE_BONUS_SUFFIX.is_match(&stripped) {
                    return (name, None);
                }
                return (stripped, Some(n));
            }
        }
        // 从关键字末尾（而非匹配开头）继续，避免跳过编号里的下一处标记
        let next = m.get(4).map(|x| x.end()).unwrap_or_else(|| m.get(0).unwrap().start() + 1);
        let next = next.min(name.len());
        if next <= offset {
            return (name, None);
        }
        offset = next;
    }
}

/// 清理专辑名：旧编码修复、格式噪声、碟号标记
pub fn clean_album(raw: &str) -> (String, Option<u32>) {
    let fixed = repair_encoding(raw).unwrap_or_else(|| raw.to_string());
    let v = strip_format_noise(&normalize_value(&fixed));
    let (stripped, disc) = strip_album_disc_marker(&v);
    (strip_format_noise(&stripped), disc)
}

// ---------------------------------------------------------------- 文件名推断

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct FileNumbers {
    pub disc: u32,
    pub track: u32,
    /// 文件名可清除的编号前缀末端（字节下标）
    pub prefix_end: usize,
}

fn prefix_end(stem: &str, end: usize) -> usize {
    let b = stem.as_bytes();
    let mut i = end.min(b.len());
    while i < b.len() && b[i].is_ascii() {
        let c = b[i];
        if c.is_ascii_whitespace() || matches!(c, b'.' | b'_' | b'-') {
            i += 1;
        } else {
            break;
        }
    }
    // 仅当后续都是 ASCII 分隔符时 i 一定在字符边界
    i
}

fn parse_u32(s: &str) -> u32 {
    s.trim_start_matches('0').parse::<u32>().unwrap_or(0)
}

static RE_FILE_LEAD: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"^\s*(?:(\d{1,2})[\s_\-.]+)?(\d{1,2})(?:\D.*)?$").unwrap());
static RE_FILE_TRACK_WORD: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)(?:^|[^a-z])track[\s_.\-]*(\d{1,2})(?:\D|$)").unwrap());

/// 文件名里的轨号/碟号（ROOMusic `inferFilenameNumbers` 五级规则，目录多数保护从略）
pub fn infer_filename_numbers(stem: &str) -> FileNumbers {
    let stem = stem.trim();
    let b = stem.as_bytes();
    let leading = b.iter().take_while(|c| c.is_ascii_digit()).count();
    // ① 纯数字 1~2 位
    if leading == b.len() && (1..=2).contains(&leading) {
        let t = parse_u32(stem);
        if t > 0 {
            return FileNumbers { disc: 0, track: t, prefix_end: b.len() };
        }
    }
    // ② `轨号 歌名` / `碟号-轨号 歌名` / `碟号.轨号`（与 ROOMusic 正则一致：整串必须匹配）
    if let Some(c) = RE_FILE_LEAD.captures(stem) {
        // 数字后紧跟 ASCII 字母的（`24K Magic`）不当轨号，避免把歌名开头数字误识别
        let first_after = stem[c.get(2).unwrap().end()..].chars().next();
        if first_after.map(|ch| ch.is_ascii_alphabetic()).unwrap_or(false) {
            // 继续走后面的规则（末尾数字 / Track NN）
        } else {
            let track = parse_u32(&c[2]);
            if track > 0 {
                let mut disc = 0u32;
                let mut pe_end = c.get(2).unwrap().end();
                if let Some(g1) = c.get(1) {
                    let sep = &stem[g1.end()..c.get(2).unwrap().start()];
                    let d = parse_u32(g1.as_str());
                    // 只有分隔符不含空白的（`1-03`）或碟号 1 位 + 轨号 2 位（`1 03`）才当碟号
                    let explicit = !sep.chars().any(|x| x.is_whitespace());
                    if d > 0 && (explicit || g1.as_str().len() == 1) {
                        disc = d;
                    } else {
                        // 当作普通轨号：`12 歌名` 之类，前缀只清掉第一个数字段之后的剩余
                        pe_end = g1.end();
                    }
                }
                return FileNumbers { disc, track, prefix_end: prefix_end(stem, pe_end) };
            }
        }
    }
    // ③ 连写 3~4 位：`103 歌名`（碟 1 轨 03）/ `0103 歌名`（碟 01 轨 03）
    if leading == 3 || (leading == 4 && b.first() == Some(&b'0')) {
        let split = leading - 2;
        let disc = parse_u32(&stem[..split]);
        let track = parse_u32(&stem[split..leading]);
        let next = b.get(leading).copied();
        let next_digit = next.map(|c| c.is_ascii_digit()).unwrap_or(false);
        let next_alpha = next.map(|c| c.is_ascii_alphabetic()).unwrap_or(false);
        if disc > 0 && track > 0 && !next_digit && !next_alpha {
            return FileNumbers { disc, track, prefix_end: prefix_end(stem, leading) };
        }
    }
    // ④ 末尾 1~2 位数字（`歌名 01` / `Track 07`）
    let trailing = b.iter().rev().take_while(|c| c.is_ascii_digit()).count();
    if (1..=2).contains(&trailing) && trailing < b.len() {
        let t = parse_u32(&stem[b.len() - trailing..]);
        if t > 0 {
            // `Track 07` 这类：把 track 前缀也清掉，标题才能干净
            let head = stem[..b.len() - trailing].trim();
            let head_low = head.to_lowercase();
            let is_track_prefix = head_low == "track" || head_low == "track." || head_low == "track-" || head_low == "track_";
            return FileNumbers { disc: 0, track: t, prefix_end: if is_track_prefix { b.len() } else { 0 } };
        }
    }
    // ⑤ `xx Track 07 yy`
    if let Some(c) = RE_FILE_TRACK_WORD.captures(stem) {
        let t = parse_u32(&c[1]);
        if t > 0 {
            let m = c.get(0).unwrap();
            let pe = if m.start() == 0 { prefix_end(stem, c.get(1).unwrap().end()) } else { 0 };
            return FileNumbers { disc: 0, track: t, prefix_end: pe };
        }
    }
    FileNumbers::default()
}

/// 文件名 `歌手 - 歌名` 拆分（只认带空格的 ` - ` 或短横线两侧都非空且左侧不超过 24 字）
pub fn split_artist_title(s: &str) -> Option<(String, String)> {
    if let Some((a, t)) = s.split_once(" - ") {
        let a = a.trim();
        let t = t.trim();
        if !a.is_empty() && !t.is_empty() {
            return Some((a.to_string(), t.to_string()));
        }
    }
    None
}

// ---------------------------------------------------------------- 目录名推断

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct FolderMeta {
    pub album: String,
    pub artist: String,
    pub year: i64,
}

static RE_FOLDER_EAC: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)^\[EAC\]\[([^\]]+)\]\[([^\]]*)\]\[([^\]]+)\]\[([^\]]+)\](?:\[([^\]]*)\])?").unwrap());
static RE_FOLDER_DATE_TITLE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"^\[([^\]]+)\]\s*(.+?)\s+((?:\[[^\]]+\]\s*)+)$").unwrap());
static RE_FOLDER_WEB: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"(?i)^(.+?)\s+-\s+(.+?)\s+\((\d{4})\)\s+-\s+WEB-DL\s+-\s+(\d+)(?:bit)?\s+(\w+)").unwrap());
static RE_FOLDER_BRACKET_SUFFIX: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"^(.+?)\s+-\s+(.+?)\s+\((\d{4})\)\s+((?:\[[^\]]+\]\s*)+)$").unwrap());
static RE_FOLDER_YEAR_ALBUM: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"^(?:(.+?)\s+-\s+)?((?:19|20)\d{2})\s+-\s+(.+)$").unwrap());
static RE_FOLDER_BRACKET_YEAR: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"^\[((?:19|20)\d{2})\]\s*(.+)$").unwrap());
static RE_FOLDER_ARTIST_ALBUM_YEAR: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"^(.+?)\s+-\s+(.+?)\s*\((\d{4})\)\s*$").unwrap());
static RE_FOLDER_ARTIST_ALBUM: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"^(.+?)\s+-\s+(.+)$").unwrap());
static RE_ALBUM_YEAR: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"^(.+?)\s*\((\d{4})\)\s*$").unwrap());

fn is_generic_folder(name: &str) -> bool {
    let k = fold_key(name);
    if k.is_empty() || k.chars().count() < 2 {
        return true;
    }
    const BAD_WORDS: &[&str] = &[
        "未命名", "新建文件夹", "未知", "未知专辑", "unknown", "unknownalbum", "music", "musiclibrary", "mymusic",
        "音乐", "音乐库", "我的音乐", "本地音乐", "曲库", "歌曲", "songs", "song", "download", "downloads", "下载",
        "桌面", "desktop", "文档", "documents", "杂项", "misc", "other", "others", "temp", "tmp", "待整理", "整理",
        "导入", "无损音乐", "音乐收藏", "专辑", "album", "albums", "nas", "data", "audio", "音频", "test", "测试",
        "sample", "samples", "临时", "备份", "backup", "合集", "精选",
    ];
    if BAD_WORDS.iter().any(|w| k == fold_key(w)) {
        return true;
    }
    // 目录名里含「测试 / test / sample / 临时 / temp / 新建文件夹」等也不当作专辑
    let low = normalize_value(name).to_lowercase();
    ["测试", "test", "sample", "临时", "temp", "新建文件夹", "未命名", "untagged", "unknown"]
        .iter()
        .any(|w| low.contains(w))
}

fn folder_text_ok(v: &str) -> bool {
    let v = v.trim();
    if v.is_empty() || is_generic_folder(v) {
        return false;
    }
    // 至少要有一个字母或汉字
    v.chars().any(|c| c.is_alphabetic())
}

/// 从目录名识别专辑信息（ROOMusic `parseFolderMetadata` 的常用子集）
pub fn parse_folder_metadata(raw_folder: &str) -> Option<FolderMeta> {
    let base = normalize_value(raw_folder);
    if base.is_empty() || base.chars().count() > 200 {
        return None;
    }
    // 先剥掉目录名末尾的碟号（`周杰伦 - 叶惠美 CD1`）
    let (base, _) = strip_album_disc_marker(&base);
    let base = base.trim().to_string();
    if base.is_empty() {
        return None;
    }
    let mut meta = FolderMeta::default();
    if let Some(c) = RE_FOLDER_EAC.captures(&base) {
        meta.artist = normalize_value(&c[3]);
        meta.album = normalize_value(&c[4]);
        meta.year = parse_folder_year(&c[1]);
    } else if let Some(c) = RE_FOLDER_DATE_TITLE.captures(&base) {
        meta.album = normalize_value(&c[2]);
        meta.year = parse_folder_year(&c[1]);
    } else if let Some(c) = RE_FOLDER_WEB.captures(&base) {
        meta.artist = normalize_value(&c[1]);
        meta.album = normalize_value(&c[2]);
        meta.year = c[3].parse().unwrap_or(0);
    } else if let Some(c) = RE_FOLDER_BRACKET_SUFFIX.captures(&base) {
        meta.artist = normalize_value(&c[1]);
        meta.album = normalize_value(&c[2]);
        meta.year = c[3].parse().unwrap_or(0);
    } else if let Some(c) = RE_FOLDER_YEAR_ALBUM.captures(&base) {
        meta.artist = c.get(1).map(|m| normalize_value(m.as_str())).unwrap_or_default();
        meta.year = c[2].parse().unwrap_or(0);
        meta.album = normalize_value(&c[3]);
    } else if let Some(c) = RE_FOLDER_BRACKET_YEAR.captures(&base) {
        meta.year = c[1].parse().unwrap_or(0);
        meta.album = normalize_value(&c[2]);
    } else if let Some(c) = RE_FOLDER_ARTIST_ALBUM_YEAR.captures(&base) {
        meta.artist = normalize_value(&c[1]);
        meta.album = normalize_value(&c[2]);
        meta.year = c[3].parse().unwrap_or(0);
    } else if let Some(c) = RE_FOLDER_ARTIST_ALBUM.captures(&base) {
        meta.artist = normalize_value(&c[1]);
        meta.album = normalize_value(&c[2]);
    } else if let Some(c) = RE_ALBUM_YEAR.captures(&base) {
        meta.album = normalize_value(&c[1]);
        meta.year = c[2].parse().unwrap_or(0);
    } else {
        meta.album = base.clone();
    }
    meta.album = strip_format_noise(&strip_album_disc_marker(&meta.album).0);
    meta.artist = clean_artist(&meta.artist);
    // 专辑名还要再剥一次碟号（先清格式噪声后可能露出碟号）
    if meta.album.is_empty() || !folder_text_ok(&meta.album) {
        return None;
    }
    if meta.album.eq_ignore_ascii_case("unknown") {
        return None;
    }
    Some(meta)
}

fn parse_folder_year(s: &str) -> i64 {
    let s = s.trim();
    if s.len() >= 4 {
        if let Ok(y) = s[..4].parse::<i64>() {
            if (1900..=2099).contains(&y) {
                return y;
            }
        }
    }
    if s.len() >= 6 {
        if let Ok(yy) = s[..2].parse::<i64>() {
            if (0..=49).contains(&yy) {
                return 2000 + yy;
            } else if (50..=99).contains(&yy) {
                return 1900 + yy;
            }
        }
    }
    0
}

// ---------------------------------------------------------------- 汇总入口

/// 扫描解析后的字段（与 library::Parsed 对应），供整理函数就地修改
pub struct TidyInput<'a> {
    pub title: &'a mut String,
    pub artist: &'a mut String,
    pub album: &'a mut String,
    pub track_no: &'a mut i64,
    pub disc_no: &'a mut i64,
    pub year: &'a mut i64,
}

/// 对一首歌的标签做整理（ROOMusic 风格），路径用于文件名 / 目录名兜底
pub fn tidy_track(f: TidyInput<'_>, file_path: &std::path::Path) {
    // 1) 旧编码修复 + 空白归一
    let fix = |s: &str| repair_encoding(s).unwrap_or_else(|| s.to_string());
    let mut title = normalize_value(&fix(f.title));
    let mut artist = normalize_value(&fix(f.artist));
    let mut album = normalize_value(&fix(f.album));

    // 2) 各类噪声清理
    title = clean_title(&title);
    album = {
        let (a, disc) = clean_album(&album);
        if *f.disc_no == 0 {
            if let Some(d) = disc {
                *f.disc_no = d as i64;
            }
        }
        a
    };

    // 3) 文件名证据：编号、歌手 - 歌名
    let stem = file_path.file_stem().and_then(|s| s.to_str()).unwrap_or("").to_string();
    let nums = infer_filename_numbers(&stem);
    if *f.track_no == 0 && nums.track > 0 {
        *f.track_no = nums.track as i64;
    }
    if *f.disc_no == 0 && nums.disc > 0 {
        *f.disc_no = nums.disc as i64;
    }
    let mut file_artist = String::new();
    if title.is_empty() {
        let rest = stem.get(nums.prefix_end..).unwrap_or(&stem).trim();
        let rest = if rest.is_empty() { stem.trim() } else { rest };
        let rest = normalize_value(rest);
        if let Some((a, t)) = split_artist_title(&rest) {
            file_artist = clean_artist(&a);
            title = clean_title(&t);
        } else {
            title = clean_title(&rest);
        }
    }

    // 4) 目录名证据：缺专辑 / 缺艺人 / 缺年份时兜底
    if let Some(parent) = file_path.parent().and_then(|p| p.file_name()).and_then(|s| s.to_str()) {
        if album.is_empty() || artist.is_empty() {
            if let Some(fm) = parse_folder_metadata(parent) {
                if album.is_empty() {
                    album = fm.album;
                }
                if artist.is_empty() && !fm.artist.is_empty() {
                    artist = fm.artist;
                }
                if *f.year == 0 && fm.year > 0 {
                    *f.year = fm.year;
                }
            }
        }
    }
    if artist.is_empty() && !file_artist.is_empty() {
        artist = file_artist;
    }

    // 5) 艺人规范化：合辑占位 → 群星；多值拆分；曲名里的嘉宾补进艺人
    artist = clean_artist(&artist);
    if !title.is_empty() {
        artist = apply_featured(&artist, &title);
    }
    album = clean_album(&album).0;

    *f.title = title;
    *f.artist = artist;
    *f.album = album;
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn format_noise_is_stripped() {
        assert_eq!(strip_format_noise("借口 [FLAC 24bit 96kHz]"), "借口");
        assert_eq!(strip_format_noise("晴天 (320kbps)"), "晴天");
        assert_eq!(strip_format_noise("Lemon Tree - FLAC"), "Lemon Tree");
        assert_eq!(strip_format_noise("七里香 24bit/96kHz"), "七里香");
        assert_eq!(strip_format_noise("2002年的第一场雪"), "2002年的第一场雪");
        assert_eq!(strip_format_noise("ALAC Sample"), "ALAC Sample");
        assert_eq!(strip_format_noise("WAV"), "WAV");
        assert_eq!(clean_title("01. 借口 [FLAC]"), "借口");
        assert_eq!(clean_title("1 - 晴天"), "晴天");
        assert_eq!(clean_title("借口（官方正式版）"), "借口");
    }

    #[test]
    fn artists_are_split_and_featured_appended() {
        assert_eq!(clean_artist("周杰伦、费玉清"), "周杰伦 / 费玉清");
        assert_eq!(clean_artist("周杰伦 feat. 费玉清"), "周杰伦 / 费玉清");
        assert_eq!(clean_artist("A; B；C"), "A / B / C");
        assert_eq!(clean_artist("Various Artists"), "群星");
        assert_eq!(clean_artist("群星"), "群星");
        assert_eq!(title_featured_artists("借口 (feat. 张三 & 李四)"), vec!["张三", "李四"]);
        assert_eq!(apply_featured("周杰伦", "借口 (feat. 张三)"), "周杰伦 feat. 张三");
        assert_eq!(apply_featured("周杰伦 / 张三", "借口 (feat. 张三)"), "周杰伦 / 张三");
        assert_eq!(title_featured_artists("普通歌名（无嘉宾）").len(), 0);
    }

    #[test]
    fn album_disc_marker_is_recognized() {
        assert_eq!(strip_album_disc_marker("范特西 (Disc 2)"), ("范特西".to_string(), Some(2)));
        assert_eq!(strip_album_disc_marker("CD1 - 叶惠美"), ("叶惠美".to_string(), Some(1)));
        assert_eq!(strip_album_disc_marker("八度空间 [Disc II]"), ("八度空间".to_string(), Some(2)));
        assert_eq!(strip_album_disc_marker("Disc 1 of 2"), ("Disc 1 of 2".to_string(), None));
        assert_eq!(strip_album_disc_marker("叶惠美"), ("叶惠美".to_string(), None));
        assert_eq!(clean_album("叶惠美 [FLAC] (CD2)"), ("叶惠美".to_string(), Some(2)));
    }

    #[test]
    fn filename_numbers_follow_roomusic_rules() {
        assert_eq!(infer_filename_numbers("01 晴天").track, 1);
        assert_eq!(infer_filename_numbers("01 晴天").disc, 0);
        assert_eq!(&"01 晴天"[..infer_filename_numbers("01 晴天").prefix_end], "01 ");
        let n = infer_filename_numbers("1-03 借口");
        assert_eq!((n.disc, n.track), (1, 3));
        assert_eq!(&"1-03 借口"[..n.prefix_end], "1-03 ");
        let n = infer_filename_numbers("0103 歌名");
        assert_eq!((n.disc, n.track), (1, 3));
        assert_eq!(infer_filename_numbers("Track 07 - 夜曲").track, 7);
        assert_eq!(infer_filename_numbers("untagged track").track, 0);
        assert_eq!(infer_filename_numbers("2002年的第一场雪").track, 0);
        assert_eq!(infer_filename_numbers("Lemon Tree").track, 0);
        assert_eq!(infer_filename_numbers("24K Magic").track, 0);
    }

    #[test]
    fn folder_metadata_is_parsed() {
        let m = parse_folder_metadata("周杰伦 - 叶惠美").unwrap();
        assert_eq!((m.artist.as_str(), m.album.as_str(), m.year), ("周杰伦", "叶惠美", 0));
        let m = parse_folder_metadata("Fools Garden - Dish of the Day").unwrap();
        assert_eq!((m.artist.as_str(), m.album.as_str()), ("Fools Garden", "Dish of the Day"));
        let m = parse_folder_metadata("[2004] 七里香").unwrap();
        assert_eq!((m.album.as_str(), m.year), ("七里香", 2004));
        let m = parse_folder_metadata("周杰伦 - 范特西 (2001)").unwrap();
        assert_eq!((m.artist.as_str(), m.album.as_str(), m.year), ("周杰伦", "范特西", 2001));
        let m = parse_folder_metadata("[EAC][2001][CD][周杰伦][范特西]").unwrap();
        assert_eq!((m.artist.as_str(), m.album.as_str(), m.year), ("周杰伦", "范特西", 2001));
        assert!(parse_folder_metadata("未命名").is_none());
        assert!(parse_folder_metadata("ALAC测试").is_none());
    }

    #[test]
    fn legacy_encodings_are_repaired() {
        assert_eq!(repair_encoding("ÀîÏãÀ¼").as_deref(), Some("李香兰"));
        assert_eq!(repair_encoding("æ\u{009d}\u{008e}é¦\u{0099}å\u{0085}°").as_deref(), Some("李香兰"));
        assert_eq!(repair_encoding("Café"), None);
        assert_eq!(repair_encoding("Björk"), None);
        assert_eq!(repair_encoding("李香兰"), None);
    }

    #[test]
    fn tidy_track_end_to_end() {
        let mut title = "01. 借口 [FLAC 24bit 96kHz]".to_string();
        let mut artist = "Various Artists".to_string();
        let mut album = "叶惠美 (Disc 2)".to_string();
        let mut track_no = 0i64;
        let mut disc_no = 0i64;
        let mut year = 0i64;
        tidy_track(
            TidyInput { title: &mut title, artist: &mut artist, album: &mut album, track_no: &mut track_no, disc_no: &mut disc_no, year: &mut year },
            std::path::Path::new("/music/周杰伦 - 叶惠美/01. 借口 [FLAC 24bit 96kHz].flac"),
        );
        assert_eq!(title, "借口");
        assert_eq!(artist, "群星");
        assert_eq!(album, "叶惠美");
        assert_eq!((track_no, disc_no), (1, 2));

        // 无标签文件：全部从文件名 / 目录名推断
        let mut title = String::new();
        let mut artist = String::new();
        let mut album = String::new();
        let mut track_no = 0i64;
        let mut disc_no = 0i64;
        let mut year = 0i64;
        tidy_track(
            TidyInput { title: &mut title, artist: &mut artist, album: &mut album, track_no: &mut track_no, disc_no: &mut disc_no, year: &mut year },
            std::path::Path::new("/music/Fools Garden - Dish of the Day/01 Lemon Tree.mp3"),
        );
        assert_eq!(title, "Lemon Tree");
        assert_eq!(artist, "Fools Garden");
        assert_eq!(album, "Dish of the Day");
        assert_eq!(track_no, 1);
        assert_eq!(year, 0);

        // 泛用目录名不当作专辑
        let mut title = String::new();
        let mut artist = String::new();
        let mut album = String::new();
        let mut track_no = 0i64;
        let mut disc_no = 0i64;
        let mut year = 0i64;
        tidy_track(
            TidyInput { title: &mut title, artist: &mut artist, album: &mut album, track_no: &mut track_no, disc_no: &mut disc_no, year: &mut year },
            std::path::Path::new("/music/未命名/untagged track.ogg"),
        );
        assert_eq!(title, "untagged track");
        assert_eq!(artist, "");
        assert_eq!(album, "");
    }

    #[test]
    fn split_artists_default_split_with_whitelist() {
        assert_eq!(split_artists("张学友/周慧敏"), vec!["张学友", "周慧敏"]);
        assert_eq!(split_artists("周慧敏 & 林隆璇"), vec!["周慧敏", "林隆璇"]);
        assert_eq!(split_artists("刘欢&范琳琳"), vec!["刘欢", "范琳琳"]);
        assert_eq!(split_artists("徐良/小凌"), vec!["徐良", "小凌"]);
        assert_eq!(split_artists("SawanoHiroyuki[nZk]/瑞葵"), vec!["SawanoHiroyuki[nZk]", "瑞葵"]);
        assert_eq!(split_artists("Mariah Carey Feat. Busta Rhymes, DJ Clue & Fabolous"), vec!["Mariah Carey", "Busta Rhymes", "DJ Clue", "Fabolous"]);
        assert_eq!(split_artists("言承旭, 吴建豪, 周渝民 & 五月天 阿信"), vec!["言承旭", "吴建豪", "周渝民", "五月天 阿信"]);
        assert_eq!(split_artists("Bruno Mars/Anderson .Paak/Silk Sonic"), vec!["Bruno Mars", "Anderson .Paak", "Silk Sonic"]);
        // 白名单：整段保护 + 前缀保护
        assert_eq!(split_artists("AC/DC"), vec!["AC/DC"]);
        assert_eq!(split_artists("Tyler, The Creator"), vec!["Tyler, The Creator"]);
        assert_eq!(split_artists("Bob Marley & The Wailers"), vec!["Bob Marley & The Wailers"]);
        assert_eq!(split_artists("Tyler, The Creator & Kali Uchis"), vec!["Tyler, The Creator", "Kali Uchis"]);
        // 占位 / 单人 / 去重 / 去空白
        assert_eq!(split_artists("群星"), vec!["群星"]);
        assert_eq!(split_artists("Various Artists"), vec!["群星"]);
        assert_eq!(split_artists("未知歌手"), vec!["未知歌手"]);
        assert_eq!(split_artists("周杰伦"), vec!["周杰伦"]);
        assert_eq!(split_artists(" 周慧敏 "), vec!["周慧敏"]);
        assert_eq!(split_artists("A & A"), vec!["A"]);
        assert!(split_artists("   ").is_empty());
    }
}
