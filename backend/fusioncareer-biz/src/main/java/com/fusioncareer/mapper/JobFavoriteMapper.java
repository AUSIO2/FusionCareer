package com.fusioncareer.mapper;

import com.fusioncareer.entity.JobFavoriteEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

@Mapper
public interface JobFavoriteMapper {

    @Insert("""
            INSERT INTO fc_job_favorite (
                user_id, job_post_id, position_name_snapshot, company_name_snapshot
            ) VALUES (
                #{userId}, #{jobPostId}, #{positionNameSnapshot}, #{companyNameSnapshot}
            )
            """)
    int saveFavorite(JobFavoriteEntity createFavorite);

    @Select("""
            SELECT user_id, job_post_id, position_name_snapshot,
                   company_name_snapshot, created_at
            FROM fc_job_favorite
            WHERE user_id = #{userId} AND job_post_id = #{jobPostId}
            FOR UPDATE
            """)
    JobFavoriteEntity loadFavoriteForUpdate(
            @Param("userId") Long readUserId,
            @Param("jobPostId") Long readJobId);

    @Delete("""
            DELETE FROM fc_job_favorite
            WHERE user_id = #{userId} AND job_post_id = #{jobPostId}
            """)
    int deleteFavorite(
            @Param("userId") Long readUserId,
            @Param("jobPostId") Long readJobId);

    @Select("""
            SELECT user_id, job_post_id, position_name_snapshot,
                   company_name_snapshot, created_at
            FROM fc_job_favorite
            WHERE user_id = #{userId}
            ORDER BY created_at DESC, job_post_id DESC
            LIMIT #{readOffset}, #{readSize}
            """)
    List<JobFavoriteEntity> loadFavorites(
            @Param("userId") Long readUserId,
            @Param("readOffset") long readOffset,
            @Param("readSize") int readSize);

    @Select("SELECT COUNT(*) FROM fc_job_favorite WHERE user_id = #{userId}")
    long countFavorites(@Param("userId") Long readUserId);

    @Select({
            "<script>",
            "SELECT job_post_id FROM fc_job_favorite",
            "WHERE user_id = #{userId}",
            "AND job_post_id IN",
            "<foreach collection='readJobIds' item='readJobId' open='(' separator=',' close=')'>",
            "#{readJobId}",
            "</foreach>",
            "</script>"
    })
    List<Long> loadFavoriteIds(
            @Param("userId") Long readUserId,
            @Param("readJobIds") Collection<Long> readJobIds);
}
