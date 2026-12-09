package com.fusioncareer.service;

import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.dto.res.JobPostResponse;

public interface JobTagManagementService {

    JobPostResponse createTaggedJob(JobPostRequest request, Long operatorUserId);

    void updateTaggedJob(Long jobPostId, JobPostRequest request, Long operatorUserId);
}
