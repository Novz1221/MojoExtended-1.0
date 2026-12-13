// Uji dengan PNG buatan Python di /tmp/pngt (dilewati kalau tidak ada).
use std::fs;

fn slim(n: &str) -> Option<i32> {
    let b = fs::read(format!("/tmp/pngt/{n}")).ok()?;
    Some(mojocore::skin_slim(&b))
}
#[test]
fn files() {
    if slim("slim_rgba.png").is_none() { return; }
    for (n, want) in [("slim_rgba.png",1),("classic_rgba.png",0),("slim_rgba16.png",1),("slim_ga.png",1),
        ("slim_pal.png",1),("slim_pal4.png",1),("rect.png",0),("hd_slim.png",1),("inter.png",-1)] {
        assert_eq!(slim(n), Some(want), "{n}");
    }
}
