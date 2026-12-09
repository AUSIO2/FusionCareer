ALTER TABLE `fc_job_post`
    ADD COLUMN `job_tags` JSON NULL
        COMMENT '人工审核岗位标签：BIG_COMPANY / COLLEGE_REFERRAL'
        AFTER `internal_remark`,
    ADD CONSTRAINT `chk_job_tags` CHECK (
        `job_tags` IS NULL OR (
            JSON_TYPE(`job_tags`) = 'ARRAY'
            AND JSON_LENGTH(`job_tags`) =
                JSON_CONTAINS(`job_tags`, JSON_QUOTE('BIG_COMPANY'))
                + JSON_CONTAINS(`job_tags`, JSON_QUOTE('COLLEGE_REFERRAL'))
            AND (
                JSON_LENGTH(`job_tags`) = 0
                OR (
                    JSON_TYPE(JSON_EXTRACT(`job_tags`, '$[0]')) = 'STRING'
                    AND (
                        JSON_LENGTH(`job_tags`) = 1
                        OR JSON_TYPE(JSON_EXTRACT(`job_tags`, '$[1]')) = 'STRING'
                    )
                )
            )
        )
    );
