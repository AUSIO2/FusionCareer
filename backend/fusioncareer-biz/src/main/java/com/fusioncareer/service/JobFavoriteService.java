package com.fusioncareer.service;

import com.fusioncareer.common.PageResult;
import com.fusioncareer.dto.res.JobFavoriteResponse;

import java.util.Collection;
import java.util.Set;

public interface JobFavoriteService {

    void saveFavorite(Long readUserId, Long readJobId);

    void deleteFavorite(Long readUserId, Long readJobId);

    PageResult<JobFavoriteResponse> loadFavorites(Long readUserId, int readPage, int readSize);

    Set<Long> loadFavoriteIds(Long readUserId, Collection<Long> readJobIds);
}
