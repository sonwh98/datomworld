pub(super) fn error_code(error: &wgpu::Error) -> i32 {
    match error {
        wgpu::Error::Validation { .. } => -7,
        wgpu::Error::OutOfMemory { .. } | wgpu::Error::Internal { .. } => -5,
    }
}
// Backend callbacks only deposit packed facts. They never enter the ABI/registry.
#[derive(Default)]
pub(super) struct AsyncFacts {
    pub ordinary: Vec<u8>,
    pub device_lost: Option<Vec<u8>>,
}
fn header(kind: u16, epoch: u32) -> Vec<u8> {
    let mut b = kind.to_le_bytes().to_vec();
    b.extend(0u64.to_le_bytes());
    b.extend(epoch.to_le_bytes());
    b
}
impl AsyncFacts {
    pub fn error(&mut self, epoch: u32, code: i32, message: &str) {
        let mut end = message.len().min(4096);
        while !message.is_char_boundary(end) {
            end -= 1;
        }
        let mut b = header(4, epoch);
        b.extend(code.to_le_bytes());
        b.extend((end as u16).to_le_bytes());
        b.extend(&message.as_bytes()[..end]);
        if self.ordinary.len() + b.len() <= 64 * 1024 {
            self.ordinary.extend(b);
        }
    }
    pub fn lost(&mut self, epoch: u32, reason: u32) {
        let mut b = header(3, epoch);
        b.extend(reason.to_le_bytes());
        self.device_lost = Some(b);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn device_loss_survives_diagnostic_saturation() {
        let mut facts = AsyncFacts::default();
        for _ in 0..100 {
            facts.error(9, -5, &"diagnostic".repeat(1000));
        }
        assert!(facts.ordinary.len() <= 64 * 1024);
        facts.lost(9, 2);
        for _ in 0..100 {
            facts.error(9, -5, "later diagnostic");
        }
        let record = facts.device_lost.unwrap();
        assert_eq!(record.len(), 18);
        assert_eq!(&record[..2], &3u16.to_le_bytes());
        assert_eq!(&record[10..14], &9u32.to_le_bytes());
        assert_eq!(&record[14..], &2u32.to_le_bytes());
        println!(
            "{}",
            r#"W0A_CHECK {"check":"device_loss_slot","status":"pass","cases":1}"#
        );
    }
}

#[cfg(test)]
mod category_tests {
    use super::*;
    #[test]
    fn async_error_categories() {
        let source = || Box::new(std::io::Error::other("test backend")) as wgpu::ErrorSource;
        let errors = [
            wgpu::Error::Validation {
                source: source(),
                description: "invalid input".into(),
            },
            wgpu::Error::OutOfMemory { source: source() },
            wgpu::Error::Internal {
                source: source(),
                description: "backend failure".into(),
            },
        ];
        for (error, expected) in errors.iter().zip([-7i32, -5, -5]) {
            let mut facts = AsyncFacts::default();
            facts.error(2, error_code(error), &error.to_string());
            assert_eq!(&facts.ordinary[14..18], &expected.to_le_bytes());
        }
        println!(
            "{}",
            r#"W0A_CHECK {"check":"async_error_categories","status":"pass","cases":3}"#
        );
    }
}
