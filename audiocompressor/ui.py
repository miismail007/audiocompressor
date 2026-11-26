"""Main window: drag-and-drop batch MP3 voice compressor."""
from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path

from PySide6.QtCore import QProcess, Qt, QUrl
from PySide6.QtGui import QBrush, QColor, QDesktopServices, QDragEnterEvent, QDropEvent
from PySide6.QtWidgets import (
    QAbstractItemView,
    QFileDialog,
    QHBoxLayout,
    QHeaderView,
    QLabel,
    QLineEdit,
    QMainWindow,
    QMessageBox,
    QProgressBar,
    QPushButton,
    QStackedWidget,
    QTableWidget,
    QTableWidgetItem,
    QVBoxLayout,
    QWidget,
)

from . import encoder

COL_FILE, COL_ORIG, COL_NEW, COL_SAVED, COL_STATUS = range(5)
GREEN = QColor("#2e7d32")
RED = QColor("#c62828")

PENDING, RUNNING, DONE, FAILED, CANCELLED = "Waiting", "Running", "Done", "Failed", "Cancelled"
SKIPPED = "Skipped"
GREY = QColor("#757575")


@dataclass
class Job:
    src: Path
    size_in: int
    row: int
    status: str = PENDING
    dst: Path | None = None
    size_out: int | None = None
    duration: float | None = None
    process: QProcess | None = None
    stderr: str = field(default="", repr=False)
    error: str = ""

    @property
    def part(self) -> Path:
        assert self.dst is not None
        return Path(str(self.dst) + ".part")


class MainWindow(QMainWindow):
    def __init__(self, ffmpeg: str) -> None:
        super().__init__()
        self.ffmpeg = ffmpeg
        self.jobs: list[Job] = []
        self.queue: list[Job] = []
        self.running: list[Job] = []
        self.out_dir_user_set = False
        self.max_parallel = max(1, min(4, (os.cpu_count() or 2) // 2))

        self.setWindowTitle("Voice Compressor — MP3 32 kbps mono")
        self.resize(820, 520)
        self.setAcceptDrops(True)
        self._build_ui()
        self._refresh()

    # ---------- UI construction ----------

    def _build_ui(self) -> None:
        root = QWidget()
        layout = QVBoxLayout(root)

        # Toolbar row
        bar = QHBoxLayout()
        self.btn_add_files = QPushButton("Add Files…")
        self.btn_add_folder = QPushButton("Add Folder…")
        self.btn_remove = QPushButton("Remove Selected")
        self.btn_clear = QPushButton("Clear List")
        for b in (self.btn_add_files, self.btn_add_folder, self.btn_remove, self.btn_clear):
            bar.addWidget(b)
        bar.addStretch(1)
        layout.addLayout(bar)

        # Drop hint / table
        self.stack = QStackedWidget()
        hint = QLabel("Drop audio files or folders here\n\n"
                      "WAV, M4A, MP3, FLAC, OGG, OPUS, WMA, AMR, … (and the audio of MP4/MOV/MKV)")
        hint.setAlignment(Qt.AlignmentFlag.AlignCenter)
        hint.setStyleSheet("QLabel { border: 2px dashed #9e9e9e; border-radius: 8px;"
                           " color: #757575; font-size: 15px; }")
        self.stack.addWidget(hint)

        self.table = QTableWidget(0, 5)
        self.table.setHorizontalHeaderLabels(["File", "Original", "Compressed", "Saved", "Status"])
        self.table.verticalHeader().setVisible(False)
        self.table.setSelectionBehavior(QAbstractItemView.SelectionBehavior.SelectRows)
        self.table.setEditTriggers(QAbstractItemView.EditTrigger.NoEditTriggers)
        hdr = self.table.horizontalHeader()
        hdr.setSectionResizeMode(COL_FILE, QHeaderView.ResizeMode.Stretch)
        for c in (COL_ORIG, COL_NEW, COL_SAVED):
            hdr.setSectionResizeMode(c, QHeaderView.ResizeMode.ResizeToContents)
        hdr.setSectionResizeMode(COL_STATUS, QHeaderView.ResizeMode.Fixed)
        self.table.setColumnWidth(COL_STATUS, 160)
        self.stack.addWidget(self.table)
        layout.addWidget(self.stack, 1)

        # Output folder row
        out_row = QHBoxLayout()
        out_row.addWidget(QLabel("Output folder:"))
        self.out_edit = QLineEdit()
        self.out_edit.setPlaceholderText("Choose where the compressed files go")
        out_row.addWidget(self.out_edit, 1)
        self.btn_browse = QPushButton("Browse…")
        self.btn_open = QPushButton("Open")
        out_row.addWidget(self.btn_browse)
        out_row.addWidget(self.btn_open)
        layout.addLayout(out_row)

        # Bottom row
        bottom = QHBoxLayout()
        self.summary = QLabel()
        bottom.addWidget(self.summary, 1)
        self.btn_cancel = QPushButton("Cancel")
        self.btn_start = QPushButton("Compress")
        self.btn_start.setDefault(True)
        self.btn_start.setMinimumWidth(120)
        bottom.addWidget(self.btn_cancel)
        bottom.addWidget(self.btn_start)
        layout.addLayout(bottom)

        self.setCentralWidget(root)

        self.btn_add_files.clicked.connect(self._pick_files)
        self.btn_add_folder.clicked.connect(self._pick_folder)
        self.btn_remove.clicked.connect(self._remove_selected)
        self.btn_clear.clicked.connect(self._clear)
        self.btn_browse.clicked.connect(self._pick_out_dir)
        self.btn_open.clicked.connect(self._open_out_dir)
        self.btn_start.clicked.connect(self._start)
        self.btn_cancel.clicked.connect(self._cancel)
        self.out_edit.textEdited.connect(lambda _: setattr(self, "out_dir_user_set", True))
        self.out_edit.textChanged.connect(lambda _: self._refresh())
        self.table.itemSelectionChanged.connect(self._refresh)

    # ---------- Adding / removing files ----------

    def dragEnterEvent(self, e: QDragEnterEvent) -> None:  # noqa: N802 (Qt API)
        if e.mimeData().hasUrls() and not self.running:
            e.acceptProposedAction()

    def dragMoveEvent(self, e) -> None:  # noqa: N802
        if e.mimeData().hasUrls() and not self.running:
            e.acceptProposedAction()

    def dropEvent(self, e: QDropEvent) -> None:  # noqa: N802
        self.add_paths([u.toLocalFile() for u in e.mimeData().urls() if u.isLocalFile()])
        e.acceptProposedAction()

    def _pick_files(self) -> None:
        patterns = " ".join(f"*{ext}" for ext in sorted(encoder.SUPPORTED_EXTS))
        files, _ = QFileDialog.getOpenFileNames(
            self, "Add audio files", "", f"Audio/Video ({patterns});;All files (*)"
        )
        self.add_paths(files)

    def _pick_folder(self) -> None:
        folder = QFileDialog.getExistingDirectory(self, "Add folder (searched recursively)")
        if folder:
            self.add_paths([folder])

    def add_paths(self, paths: list[str]) -> None:
        existing = {j.src.resolve() for j in self.jobs}
        new = [p for p in encoder.collect_files(paths) if p.resolve() not in existing]
        if paths and not new:
            self.statusBar().showMessage("No new supported audio files found.", 4000)
            return
        for src in new:
            try:
                size = src.stat().st_size
            except OSError:
                continue
            row = self.table.rowCount()
            self.table.insertRow(row)
            job = Job(src=src, size_in=size, row=row)
            self.jobs.append(job)

            name = QTableWidgetItem(src.name)
            name.setToolTip(str(src))
            self.table.setItem(row, COL_FILE, name)
            self.table.setItem(row, COL_ORIG, self._num_item(encoder.human_size(size)))
            self.table.setItem(row, COL_NEW, self._num_item(""))
            self.table.setItem(row, COL_SAVED, self._num_item(""))
            bar = QProgressBar()
            bar.setRange(0, 100)
            bar.setValue(0)
            bar.setTextVisible(True)
            self.table.setCellWidget(row, COL_STATUS, bar)
            self._set_status(job, PENDING)

        # Suggest "<first file's folder>/Compressed" until the user picks something.
        if new and not self.out_dir_user_set:
            self.out_edit.setText(str(self.jobs[0].src.parent / "Compressed"))
        self._refresh()

    def _remove_selected(self) -> None:
        rows = sorted({i.row() for i in self.table.selectedIndexes()}, reverse=True)
        for r in rows:
            self.table.removeRow(r)
        removed = set(rows)
        self.jobs = [j for j in self.jobs if j.row not in removed]
        for i, j in enumerate(self.jobs):
            j.row = i
        self._refresh()

    def _clear(self) -> None:
        self.table.setRowCount(0)
        self.jobs.clear()
        self._refresh()

    # ---------- Output folder ----------

    def _pick_out_dir(self) -> None:
        start = self.out_edit.text() or (str(self.jobs[0].src.parent) if self.jobs else "")
        folder = QFileDialog.getExistingDirectory(self, "Choose output folder", start)
        if folder:
            self.out_dir_user_set = True
            self.out_edit.setText(folder)

    def _open_out_dir(self) -> None:
        d = Path(self.out_edit.text().strip())
        if d.is_dir():
            QDesktopServices.openUrl(QUrl.fromLocalFile(str(d)))

    # ---------- Running ----------

    def _start(self) -> None:
        text = self.out_edit.text().strip()
        if not text:
            QMessageBox.warning(self, "No output folder", "Choose an output folder first.")
            return
        out_dir = Path(text)
        try:
            out_dir.mkdir(parents=True, exist_ok=True)
        except OSError as exc:
            QMessageBox.critical(self, "Output folder", f"Cannot create output folder:\n{exc}")
            return

        todo = [j for j in self.jobs if j.status in (PENDING, FAILED, CANCELLED)]
        if not todo:
            return
        reserved: set[Path] = set()
        for j in todo:
            j.dst = encoder.unique_output_path(out_dir, j.src, reserved)
            j.size_out = None
            j.error = ""
            self._set_status(j, PENDING)
            self.table.item(j.row, COL_NEW).setText("")
            self.table.item(j.row, COL_SAVED).setText("")
        self.queue = todo
        self._pump()
        self._refresh()

    def _pump(self) -> None:
        while self.queue and len(self.running) < self.max_parallel:
            self._launch(self.queue.pop(0))
        self._refresh()

    def _launch(self, job: Job) -> None:
        assert job.dst is not None
        job.stderr = ""
        job.duration = None
        proc = QProcess(self)
        proc.setProgram(self.ffmpeg)
        proc.setArguments(encoder.build_command(self.ffmpeg, job.src, job.part)[1:])
        proc.readyReadStandardOutput.connect(lambda j=job: self._on_stdout(j))
        proc.readyReadStandardError.connect(lambda j=job: self._on_stderr(j))
        proc.finished.connect(lambda code, _status, j=job: self._on_finished(j, code))
        proc.errorOccurred.connect(lambda err, j=job: self._on_error(j, err))
        job.process = proc
        self.running.append(job)
        self._set_status(job, RUNNING, 0)
        proc.start()

    def _on_stdout(self, job: Job) -> None:
        if job.process is None:
            return
        data = bytes(job.process.readAllStandardOutput()).decode("utf-8", "replace")
        pos = encoder.parse_progress(data)
        if pos is not None and job.duration:
            self._set_status(job, RUNNING, min(99, int(pos / job.duration * 100)))

    def _on_stderr(self, job: Job) -> None:
        if job.process is None:
            return
        job.stderr += bytes(job.process.readAllStandardError()).decode("utf-8", "replace")
        job.stderr = job.stderr[-8000:]  # keep only the tail for error reporting
        if job.duration is None:
            job.duration = encoder.parse_duration(job.stderr)

    def _on_error(self, job: Job, err: QProcess.ProcessError) -> None:
        # FailedToStart never emits finished(); other errors do, and are handled there.
        if err == QProcess.ProcessError.FailedToStart and job in self.running:
            job.error = "Could not start ffmpeg."
            self._finish(job, ok=False)

    def _on_finished(self, job: Job, code: int) -> None:
        if job not in self.running:  # already handled (cancelled / failed to start)
            return
        ok = code == 0 and job.part.exists()
        if ok and job.part.stat().st_size >= job.size_in:
            # Source was already at or below 32 kbps: re-encoding only makes it
            # bigger and worse. Discard the result and leave the original alone.
            self._skip(job, job.part.stat().st_size)
            return
        if ok:
            try:
                os.replace(job.part, job.dst)
                job.size_out = job.dst.stat().st_size
            except OSError as exc:
                ok, job.error = False, str(exc)
        else:
            lines = [ln for ln in job.stderr.strip().splitlines() if ln.strip()]
            job.error = lines[-1] if lines else f"ffmpeg exited with code {code}"
        self._finish(job, ok)

    def _finish(self, job: Job, ok: bool) -> None:
        if job in self.running:
            self.running.remove(job)
        if job.process is not None:
            job.process.deleteLater()
            job.process = None
        if ok:
            self._set_status(job, DONE, 100)
            self._show_result(job)
        else:
            self._delete_part(job)
            self._set_status(job, FAILED)
            err = self.table.item(job.row, COL_SAVED)
            err.setText("Error")
            err.setForeground(QBrush(RED))
            err.setToolTip(job.error)
        self._pump()

    def _skip(self, job: Job, would_be: int) -> None:
        if job in self.running:
            self.running.remove(job)
        if job.process is not None:
            job.process.deleteLater()
            job.process = None
        self._delete_part(job)
        job.error = (f"Already smaller than a 32 kbps MP3 would be "
                     f"({encoder.human_size(job.size_in)} vs {encoder.human_size(would_be)}). "
                     f"Nothing was written; keep the original.")
        self._set_status(job, SKIPPED, 100)
        note = self.table.item(job.row, COL_SAVED)
        note.setText("Already small")
        note.setForeground(QBrush(GREY))
        note.setToolTip(job.error)
        self._pump()

    def _cancel(self) -> None:
        self.queue.clear()
        for job in list(self.running):
            proc = job.process
            self.running.remove(job)
            if proc is not None:
                proc.kill()
                proc.waitForFinished(3000)
                proc.deleteLater()
            job.process = None
            self._delete_part(job)
            self._set_status(job, CANCELLED)
        for job in self.jobs:
            if job.status == PENDING and job.dst is not None:
                job.dst = None
        self._refresh()

    @staticmethod
    def _delete_part(job: Job) -> None:
        if job.dst is not None:
            try:
                job.part.unlink(missing_ok=True)
            except OSError:
                pass

    def closeEvent(self, e) -> None:  # noqa: N802
        if self.running:
            answer = QMessageBox.question(
                self, "Compression in progress", "Stop compressing and quit?"
            )
            if answer != QMessageBox.StandardButton.Yes:
                e.ignore()
                return
            self._cancel()
        e.accept()

    # ---------- Display helpers ----------

    @staticmethod
    def _num_item(text: str) -> QTableWidgetItem:
        item = QTableWidgetItem(text)
        item.setTextAlignment(Qt.AlignmentFlag.AlignRight | Qt.AlignmentFlag.AlignVCenter)
        return item

    def _set_status(self, job: Job, status: str, percent: int | None = None) -> None:
        job.status = status
        bar = self.table.cellWidget(job.row, COL_STATUS)
        if not isinstance(bar, QProgressBar):
            return
        if percent is not None:
            bar.setValue(percent)
        elif status in (PENDING, CANCELLED, FAILED):
            bar.setValue(0)
        bar.setFormat(f"{status} %p%" if status == RUNNING else status)
        bar.setToolTip(job.error or (str(job.dst) if job.dst else ""))

    def _show_result(self, job: Job) -> None:
        assert job.size_out is not None
        self.table.item(job.row, COL_NEW).setText(encoder.human_size(job.size_out))
        saved = self.table.item(job.row, COL_SAVED)
        if job.size_in > 0:
            pct = (1 - job.size_out / job.size_in) * 100
            saved.setText(f"{pct:.0f}%")
            saved.setForeground(QBrush(GREEN))

    def _refresh(self) -> None:
        busy = bool(self.running)
        self.stack.setCurrentIndex(1 if self.jobs else 0)
        for w in (self.btn_add_files, self.btn_add_folder, self.btn_clear,
                  self.btn_browse, self.out_edit):
            w.setEnabled(not busy)
        self.btn_remove.setEnabled(not busy and bool(self.table.selectedIndexes()))
        has_work = any(j.status in (PENDING, FAILED, CANCELLED) for j in self.jobs)
        self.btn_start.setEnabled(not busy and has_work and bool(self.out_edit.text().strip()))
        self.btn_cancel.setEnabled(busy)
        self.btn_open.setEnabled(Path(self.out_edit.text().strip()).is_dir()
                                 if self.out_edit.text().strip() else False)

        done = [j for j in self.jobs if j.status == DONE and j.size_out is not None]
        failed = sum(1 for j in self.jobs if j.status == FAILED)
        if not self.jobs:
            text = ""
        elif busy or self.queue:
            text = f"Compressing… {len(done)}/{len(done) + len(self.running) + len(self.queue)} done"
        else:
            text = f"{len(self.jobs)} file(s)"
        if done:
            before = sum(j.size_in for j in done)
            after = sum(j.size_out or 0 for j in done)
            pct = (1 - after / before) * 100 if before else 0
            text += (f"  ·  {encoder.human_size(before)} → {encoder.human_size(after)}"
                     f"  ({pct:.0f}% smaller)")
        skipped = sum(1 for j in self.jobs if j.status == SKIPPED)
        if skipped:
            text += f"  ·  {skipped} skipped (already small)"
        if failed:
            text += f"  ·  {failed} failed (hover for details)"
        self.summary.setText(text)
