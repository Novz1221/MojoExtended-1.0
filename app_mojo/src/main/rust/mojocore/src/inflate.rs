//! Dekompresi DEFLATE (RFC 1951) bergaya "puff", streaming: masukan dari `Read`, keluaran lewat jendela 32 KB.
use std::io::Read;

const MAXBITS: usize = 15;
const WIN: usize = 32768;

/// Keluaran: jendela geser untuk back-reference + penyangga yang dikirim ke `sink` per potongan.
pub struct Out<'a> {
    win: Vec<u8>,
    pos: u64,
    chunk: Vec<u8>,
    sink: &'a mut dyn FnMut(&[u8]) -> bool,
    pub total: u64,
    limit: u64,
}

impl<'a> Out<'a> {
    pub fn new(sink: &'a mut dyn FnMut(&[u8]) -> bool, limit: u64) -> Out<'a> {
        Out { win: vec![0; WIN], pos: 0, chunk: Vec::with_capacity(16384), sink, total: 0, limit }
    }

    fn push(&mut self, b: u8) -> Option<()> {
        if self.total >= self.limit {
            return None;
        }
        self.win[(self.pos as usize) & (WIN - 1)] = b;
        self.pos += 1;
        self.total += 1;
        self.chunk.push(b);
        if self.chunk.len() >= 16384 {
            self.flush()?;
        }
        Some(())
    }

    fn copy_back(&mut self, dist: usize, len: usize) -> Option<()> {
        if dist == 0 || dist as u64 > self.pos.min(WIN as u64) {
            return None;
        }
        for _ in 0..len {
            let b = self.win[((self.pos - dist as u64) as usize) & (WIN - 1)];
            self.push(b)?;
        }
        Some(())
    }

    /// Tulis data mentah (blok stored dari zip) tanpa dekompresi; menghormati batas ukuran.
    pub fn write_stored(&mut self, data: &[u8]) -> bool {
        for &b in data {
            if self.push(b).is_none() {
                return false;
            }
        }
        true
    }

    pub fn flush(&mut self) -> Option<()> {
        if self.chunk.is_empty() {
            return Some(());
        }
        let ok = (self.sink)(&self.chunk);
        self.chunk.clear();
        if ok { Some(()) } else { None }
    }
}

struct Bits<R: Read> {
    r: R,
    buf: Vec<u8>,
    pos: usize,
    len: usize,
    bitbuf: u32,
    bitcnt: u32,
}

impl<R: Read> Bits<R> {
    fn new(r: R) -> Self {
        Bits { r, buf: vec![0; 65536], pos: 0, len: 0, bitbuf: 0, bitcnt: 0 }
    }

    fn byte(&mut self) -> Option<u8> {
        if self.pos == self.len {
            loop {
                match self.r.read(&mut self.buf) {
                    Ok(0) => return None,
                    Ok(n) => {
                        self.len = n;
                        self.pos = 0;
                        break;
                    }
                    Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
                    Err(_) => return None,
                }
            }
        }
        let b = self.buf[self.pos];
        self.pos += 1;
        Some(b)
    }

    fn need(&mut self, n: u32) -> Option<u32> {
        while self.bitcnt < n {
            let b = self.byte()? as u32;
            self.bitbuf |= b << self.bitcnt;
            self.bitcnt += 8;
        }
        let v = self.bitbuf & ((1u32 << n) - 1);
        self.bitbuf >>= n;
        self.bitcnt -= n;
        Some(v)
    }

    fn align(&mut self) {
        self.bitbuf = 0;
        self.bitcnt = 0;
    }
}

struct Huffman {
    count: [u16; MAXBITS + 1],
    symbol: Vec<u16>,
}

impl Huffman {
    fn new(lengths: &[u8]) -> Option<Huffman> {
        let mut count = [0u16; MAXBITS + 1];
        for &l in lengths {
            count[l as usize] += 1;
        }
        let mut left: i32 = 1;
        for len in 1..=MAXBITS {
            left <<= 1;
            left -= count[len] as i32;
            if left < 0 {
                return None; // oversubscribed
            }
        }
        let mut offs = [0u16; MAXBITS + 1];
        for len in 1..MAXBITS {
            offs[len + 1] = offs[len] + count[len];
        }
        let mut symbol = vec![0u16; lengths.len()];
        for (s, &l) in lengths.iter().enumerate() {
            if l != 0 {
                symbol[offs[l as usize] as usize] = s as u16;
                offs[l as usize] += 1;
            }
        }
        Some(Huffman { count, symbol })
    }

    fn decode<R: Read>(&self, b: &mut Bits<R>) -> Option<u16> {
        let (mut code, mut first, mut index) = (0i32, 0i32, 0i32);
        for len in 1..=MAXBITS {
            code |= b.need(1)? as i32;
            let count = self.count[len] as i32;
            if code - count < first {
                return self.symbol.get((index + (code - first)) as usize).copied();
            }
            index += count;
            first += count;
            first <<= 1;
            code <<= 1;
        }
        None
    }
}

const LBASE: [u16; 29] = [
    3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131,
    163, 195, 227, 258,
];
const LEXT: [u8; 29] = [0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0];
const DBASE: [u16; 30] = [
    1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537,
    2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
];
const DEXT: [u8; 30] = [
    0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13,
];

fn codes<R: Read>(b: &mut Bits<R>, out: &mut Out, lit: &Huffman, dist: &Huffman) -> Option<()> {
    loop {
        let sym = lit.decode(b)? as usize;
        if sym < 256 {
            out.push(sym as u8)?;
        } else if sym == 256 {
            return Some(());
        } else {
            let s = sym - 257;
            if s >= 29 {
                return None;
            }
            let len = LBASE[s] as usize + b.need(LEXT[s] as u32)? as usize;
            let ds = dist.decode(b)? as usize;
            if ds >= 30 {
                return None;
            }
            let d = DBASE[ds] as usize + b.need(DEXT[ds] as u32)? as usize;
            out.copy_back(d, len)?;
        }
    }
}

/// Dekompresi aliran deflate mentah dari `r` ke `out`. None kalau data rusak / melewati batas.
pub fn inflate<R: Read>(r: R, out: &mut Out) -> Option<()> {
    let mut b = Bits::new(r);
    loop {
        let last = b.need(1)?;
        match b.need(2)? {
            0 => {
                b.align();
                let mut h = [0u8; 4];
                for x in h.iter_mut() {
                    *x = b.byte()?;
                }
                let len = u16::from_le_bytes([h[0], h[1]]) as usize;
                let nlen = u16::from_le_bytes([h[2], h[3]]);
                if len as u16 != !nlen {
                    return None;
                }
                for _ in 0..len {
                    let c = b.byte()?;
                    out.push(c)?;
                }
            }
            1 => {
                let mut l = [0u8; 288];
                for (i, v) in l.iter_mut().enumerate() {
                    *v = if i < 144 { 8 } else if i < 256 { 9 } else if i < 280 { 7 } else { 8 };
                }
                let lit = Huffman::new(&l)?;
                let dist = Huffman::new(&[5u8; 30])?;
                codes(&mut b, out, &lit, &dist)?;
            }
            2 => {
                let nlen = b.need(5)? as usize + 257;
                let ndist = b.need(5)? as usize + 1;
                let ncode = b.need(4)? as usize + 4;
                if nlen > 286 || ndist > 30 {
                    return None;
                }
                const ORDER: [usize; 19] = [16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15];
                let mut lengths = [0u8; 320];
                for &o in ORDER.iter().take(ncode) {
                    lengths[o] = b.need(3)? as u8;
                }
                let lencode = Huffman::new(&lengths[..19])?;
                let mut lengths = [0u8; 320];
                let mut idx = 0;
                while idx < nlen + ndist {
                    let sym = lencode.decode(&mut b)?;
                    if sym < 16 {
                        lengths[idx] = sym as u8;
                        idx += 1;
                    } else {
                        let (val, rep) = match sym {
                            16 => {
                                if idx == 0 {
                                    return None;
                                }
                                (lengths[idx - 1], 3 + b.need(2)? as usize)
                            }
                            17 => (0, 3 + b.need(3)? as usize),
                            _ => (0, 11 + b.need(7)? as usize),
                        };
                        if idx + rep > nlen + ndist {
                            return None;
                        }
                        for _ in 0..rep {
                            lengths[idx] = val;
                            idx += 1;
                        }
                    }
                }
                let lit = Huffman::new(&lengths[..nlen])?;
                let dist = Huffman::new(&lengths[nlen..nlen + ndist])?;
                codes(&mut b, out, &lit, &dist)?;
            }
            _ => return None,
        }
        if last == 1 {
            return out.flush();
        }
    }
}

/// Dekompresi aliran zlib (header 2 byte + deflate) di memori. `limit` = batas ukuran keluaran.
pub fn zlib_decompress(data: &[u8], limit: usize) -> Option<Vec<u8>> {
    if data.len() < 2 || (data[0] & 0x0f) != 8 {
        return None;
    }
    let mut res = Vec::new();
    {
        let mut sink = |c: &[u8]| {
            res.extend_from_slice(c);
            true
        };
        let mut out = Out::new(&mut sink, limit as u64 + 1);
        inflate(&data[2..], &mut out)?;
        if out.total > limit as u64 {
            return None;
        }
    }
    Some(res)
}
