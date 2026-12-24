//! LRC 歌词解析与当前行定位。

/// 解析 LRC：支持一行多个时间标签 `[mm:ss.xx][mm:ss.xxx]text`，忽略元信息标签（`[ti:...]` 等）。
/// 返回按时间升序的 `(毫秒, 文本)`。
pub fn parse_lrc(content: &str) -> Vec<(i64, String)> {
    let mut out: Vec<(i64, String)> = Vec::new();
    for raw in content.lines() {
        let line = raw.trim();
        if line.is_empty() {
            continue;
        }
        let mut rest = line;
        let mut times: Vec<i64> = Vec::new();
        while rest.starts_with('[') {
            let Some(end) = rest.find(']') else { break };
            let tag = &rest[1..end];
            if let Some(ms) = parse_time_tag(tag) {
                times.push(ms);
                rest = &rest[end + 1..];
            } else {
                // 非时间标签（ti/ar/al/by/offset…）：整行跳过
                times.clear();
                rest = "";
                break;
            }
        }
        let text = rest.trim().to_string();
        if text.is_empty() {
            // 空行（间奏）保留时间点，方便高亮停在空行
            for t in times {
                out.push((t, String::new()));
            }
            continue;
        }
        for t in times {
            out.push((t, text.clone()));
        }
    }
    out.sort_by_key(|(t, _)| *t);
    out
}

fn parse_time_tag(tag: &str) -> Option<i64> {
    let (mm, rest) = tag.split_once(':')?;
    let mm: i64 = mm.trim().parse().ok()?;
    let (ss, frac) = match rest.split_once('.') {
        Some((a, b)) => (a, Some(b)),
        None => (rest, None),
    };
    let ss: i64 = ss.trim().parse().ok()?;
    let ms = match frac {
        Some(f) => {
            let digits: String = f.chars().filter(|c| c.is_ascii_digit()).collect();
            if digits.is_empty() {
                0
            } else {
                let v: i64 = digits.parse().ok()?;
                match digits.len() {
                    1 => v * 100,
                    2 => v * 10,
                    _ => v / 10_i64.pow((digits.len() - 3) as u32),
                }
            }
        }
        None => 0,
    };
    Some(mm * 60_000 + ss * 1000 + ms)
}

/// 当前播放位置对应的歌词行下标（最后一个 `time <= pos` 的行）；没有则 0。
pub fn current_line(lines: &[(i64, String)], pos_ms: i64) -> usize {
    if lines.is_empty() {
        return 0;
    }
    match lines.binary_search_by(|(t, _)| t.cmp(&pos_ms)) {
        Ok(i) => i,
        Err(0) => 0,
        Err(i) => i - 1,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_multiple_tags_and_offsets() {
        let lrc = "[ti:测试]\n[00:01.00]第一行\n[00:02.50][00:05.000]副歌\n[01:02.30]结尾\n";
        let lines = parse_lrc(lrc);
        assert_eq!(
            lines,
            vec![
                (1000, "第一行".to_string()),
                (2500, "副歌".to_string()),
                (5000, "副歌".to_string()),
                (62300, "结尾".to_string()),
            ]
        );
        assert_eq!(current_line(&lines, 0), 0);
        assert_eq!(current_line(&lines, 2500), 1);
        assert_eq!(current_line(&lines, 4999), 1);
        assert_eq!(current_line(&lines, 9999), 2);
        assert_eq!(current_line(&lines, 70000), 3);
    }

    #[test]
    fn empty_content() {
        assert!(parse_lrc("").is_empty());
        assert_eq!(current_line(&[], 1234), 0);
    }
}
