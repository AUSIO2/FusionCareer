package com.fusioncareer.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.fusioncareer.common.PageResult;
import com.fusioncareer.dto.req.JobPostQueryRequest;
import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.dto.req.JobPostEvidenceMergeRequest;
import com.fusioncareer.dto.req.JobRecycleRequest;
import com.fusioncareer.dto.res.JobPostAdminResponse;
import com.fusioncareer.dto.res.JobPostResponse;
import com.fusioncareer.entity.JobPostEntity;

import java.util.List;
import java.util.Collection;

public interface JobPostService extends IService<JobPostEntity> {

    JobPostResponse createJobPost(JobPostRequest request);

    void createJobPostBatch(List<JobPostRequest> requests);

    JobPostResponse getJobPost(Long id);

    JobPostResponse getInternalJobPost(Long id);

    JobPostResponse getVisibleJobPost(Long id);

    JobPostEntity getVisibleJob(Long id);

    List<JobPostResponse> listVisibleJobPostsByIds(Collection<Long> ids);

    JobPostAdminResponse getAdminJobPost(Long id);

    PageResult<JobPostResponse> listJobPosts(JobPostQueryRequest query);

    PageResult<JobPostAdminResponse> listAdminJobPosts(JobPostQueryRequest query);

    PageResult<JobPostAdminResponse> listJobs(JobPostQueryRequest query);

    PageResult<JobPostResponse> listPublishedJobPosts(JobPostQueryRequest query);

    void updateJobPost(Long id, JobPostRequest request);

    JobPostAdminResponse mergeJobPostEvidence(Long id, JobPostEvidenceMergeRequest request);

    void recycleJob(Long id, String reason);

    void recycleJob(Long id, String reason, Long expectedVersion);

    void recycleJobs(List<JobRecycleRequest> requests);

    void restoreJob(Long id);

    void restoreJob(Long id, Long expectedVersion);

    void deleteJobPost(Long id);

    void deleteJobPost(Long id, Long expectedVersion);
}
