package com.campus.contest.searchsync.db;

import com.campus.contest.searchsync.model.ContestSearchRow;

import java.util.List;
import java.util.Optional;

public interface IncrementalContestSource extends ContestSearchSource {

    Optional<ContestSearchRow> findEdition(long editionId);

    List<ContestSearchRow> findEditionsByContest(long contestId);

    List<Long> findEditionIdsByContestIncludingDeleted(long contestId);

    List<ContestSearchRow> findAllActiveEditions();
}
