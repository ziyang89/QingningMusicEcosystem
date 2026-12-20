use lofty::prelude::*;
use lofty::probe::Probe;

#[test]
fn inspect_pictures() {
    for p in [
        "../testdata/music/林忆莲 - 这些那些/01 这些那些.flac",
        "../testdata/music/Fools Garden - Dish of the Day/01 Lemon Tree.mp3",
        "../testdata/music/周杰伦 - 叶惠美/01 晴天.mp3",
    ] {
        if !std::path::Path::new(p).exists() {
            println!("skip (missing fixture): {p}");
            continue;
        }
        let pr = Probe::open(p).unwrap();
        let pr = pr.guess_file_type().unwrap();
        let tf = pr.read().unwrap();
        println!("FILE {} tags={} file_type={:?}", p, tf.tags().len(), tf.file_type());
        for t in tf.tags() {
            println!("  tag {:?} pictures={} items={}", t.tag_type(), t.pictures().len(), t.items().count());
            for it in t.items() {
                println!("    key={:?}", it.key());
            }
        }
    }
}
