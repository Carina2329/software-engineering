package com.campus.contest.searchsync.db;

import com.campus.contest.searchsync.model.ContestSearchRow;

import java.util.List;

public interface ContestSearchSource {

    long count();

    List<ContestSearchRow> fetchAfter(long editionIdExclusive, int limit);
}
