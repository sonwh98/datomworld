use std::collections::VecDeque;

/// Device-wide signals are independent of any logical context's fact queue.
#[derive(Default)]
pub(super) struct DeviceSignals {
    pub lost: Option<(u32, String)>,
    pub errors: VecDeque<(i32, String)>,
}

impl DeviceSignals {
    pub fn error(&mut self, code: i32, message: String) {
        if self.errors.len() < 64 {
            self.errors.push_back((code, message));
        }
    }
}

/// Context-local mapping and completion deposited by native callbacks.
pub(super) struct BatchInbox<M> {
    pub completed: Option<(u64, u32)>,
    pub mapped: VecDeque<M>,
}

impl<M> Default for BatchInbox<M> {
    fn default() -> Self {
        Self {
            completed: None,
            mapped: VecDeque::new(),
        }
    }
}

impl<M> BatchInbox<M> {
    pub fn complete(&mut self, sequence: u64, epoch: u32) {
        if self
            .completed
            .is_none_or(|(previous, _)| previous < sequence)
        {
            self.completed = Some((sequence, epoch));
        }
    }
}

pub(super) fn error_code(error: &wgpu::Error) -> i32 {
    match error {
        wgpu::Error::Validation { .. } => -7,
        wgpu::Error::OutOfMemory { .. } | wgpu::Error::Internal { .. } => -5,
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
            let mut facts = DeviceSignals::default();
            facts.error(error_code(error), error.to_string());
            assert_eq!(facts.errors.pop_front().unwrap().0, expected);
        }
        println!(
            "{}",
            r#"W0A_CHECK {"check":"async_error_categories","status":"pass","cases":3}"#
        );
    }
}
