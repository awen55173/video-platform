package com.mos.search.model.doc;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.DateFormat;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;
import org.springframework.data.elasticsearch.annotations.FieldType;
import org.springframework.data.elasticsearch.annotations.InnerField;
import org.springframework.data.elasticsearch.annotations.MultiField;

import java.time.LocalDateTime;
import java.util.List;

import static com.mos.search.model.doc.SearchIndexConstants.IK_INDEX_ANALYZER;
import static com.mos.search.model.doc.SearchIndexConstants.IK_SEARCH_ANALYZER;
import static com.mos.search.model.doc.SearchIndexConstants.VIDEO_INDEX_ALIAS;

/**
 * Elasticsearch 视频搜索文档（索引使用 ik_max_word、查询使用 ik_smart，指向别名 mos_video）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(indexName = VIDEO_INDEX_ALIAS, createIndex = false)
public class VideoDoc {

    @Id
    private Long id;

    @Field(type = FieldType.Text, analyzer = IK_INDEX_ANALYZER, searchAnalyzer = IK_SEARCH_ANALYZER)
    private String title;

    @Field(type = FieldType.Text, analyzer = IK_INDEX_ANALYZER, searchAnalyzer = IK_SEARCH_ANALYZER)
    private String description;

    @MultiField(
            mainField = @Field(type = FieldType.Text, analyzer = IK_INDEX_ANALYZER, searchAnalyzer = IK_SEARCH_ANALYZER),
            otherFields = @InnerField(suffix = "keyword", type = FieldType.Keyword)
    )
    private List<String> tags;

    @Field(type = FieldType.Long)
    private Long userId;

    @MultiField(
            mainField = @Field(type = FieldType.Text, analyzer = IK_INDEX_ANALYZER, searchAnalyzer = IK_SEARCH_ANALYZER),
            otherFields = @InnerField(suffix = "keyword", type = FieldType.Keyword)
    )
    private String nickname;

    @Field(type = FieldType.Keyword, index = false)
    private String coverUrl;

    @Field(type = FieldType.Double)
    private Double duration;

    @Field(type = FieldType.Long)
    private Long viewCount;

    @Field(type = FieldType.Long)
    private Long bulletCount;

    @Field(
            type = FieldType.Date,
            format = {DateFormat.date_hour_minute_second_millis, DateFormat.date_hour_minute_second}
    )
    private LocalDateTime createTime;
}
