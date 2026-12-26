package biz.brumm.domain.port.out;

import biz.brumm.domain.model.RunTrajectory;

import java.io.IOException;

/**
 * Archiv fuer Run-Trajektorien (P4-27). Abgeschlossene Trajektorien werden vor dem Loeschen
 * durch Budget- oder Retention-Bereinigung hier abgelegt.
 */
public interface RunHistoryArchive {

    void archive(RunTrajectory trajectory) throws IOException;
}
