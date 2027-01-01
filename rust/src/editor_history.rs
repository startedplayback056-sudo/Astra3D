//! Bounded scene snapshot history used by the Android editor through JNI.

#[derive(Debug)]
pub struct EditorHistory {
    undo: Vec<String>,
    redo: Vec<String>,
    capacity: usize,
}

impl Default for EditorHistory {
    fn default() -> Self {
        Self::new(64)
    }
}

impl EditorHistory {
    pub fn new(capacity: usize) -> Self {
        Self {
            undo: Vec::new(),
            redo: Vec::new(),
            capacity: capacity.max(1),
        }
    }

    /// Store the scene before a user edit. A new edit invalidates the redo branch.
    pub fn checkpoint(&mut self, snapshot: String) {
        if self.undo.last() != Some(&snapshot) {
            self.undo.push(snapshot);
            if self.undo.len() > self.capacity {
                self.undo.remove(0);
            }
        }
        self.redo.clear();
    }

    /// Move the current scene to redo and return the previous scene, if available.
    pub fn undo(&mut self, current: String) -> Option<String> {
        let previous = self.undo.pop()?;
        if self.redo.last() != Some(&current) {
            self.redo.push(current);
            if self.redo.len() > self.capacity {
                self.redo.remove(0);
            }
        }
        Some(previous)
    }

    /// Move the current scene to undo and return the next scene, if available.
    pub fn redo(&mut self, current: String) -> Option<String> {
        let next = self.redo.pop()?;
        if self.undo.last() != Some(&current) {
            self.undo.push(current);
            if self.undo.len() > self.capacity {
                self.undo.remove(0);
            }
        }
        Some(next)
    }

    pub fn clear(&mut self) {
        self.undo.clear();
        self.redo.clear();
    }

    pub fn can_undo(&self) -> bool {
        !self.undo.is_empty()
    }

    pub fn can_redo(&self) -> bool {
        !self.redo.is_empty()
    }
}

#[cfg(test)]
mod tests {
    use super::EditorHistory;

    #[test]
    fn undo_restores_previous_snapshot() {
        let mut history = EditorHistory::default();
        history.checkpoint("scene-a".into());
        assert_eq!(history.undo("scene-b".into()).as_deref(), Some("scene-a"));
        assert!(history.can_redo());
    }

    #[test]
    fn redo_restores_undone_snapshot() {
        let mut history = EditorHistory::default();
        history.checkpoint("scene-a".into());
        assert_eq!(history.undo("scene-b".into()).as_deref(), Some("scene-a"));
        assert_eq!(history.redo("scene-a".into()).as_deref(), Some("scene-b"));
        assert!(history.can_undo());
    }

    #[test]
    fn new_edit_clears_redo_branch() {
        let mut history = EditorHistory::default();
        history.checkpoint("a".into());
        let _ = history.undo("b".into());
        history.checkpoint("a".into());
        assert!(!history.can_redo());
    }

    #[test]
    fn history_is_bounded() {
        let mut history = EditorHistory::new(2);
        history.checkpoint("a".into());
        history.checkpoint("b".into());
        history.checkpoint("c".into());
        assert_eq!(history.undo("d".into()).as_deref(), Some("c"));
        assert_eq!(history.undo("c".into()).as_deref(), Some("b"));
        assert!(!history.can_undo());
    }
}
