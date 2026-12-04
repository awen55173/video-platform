package com.mos.search.model.doc;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;
import org.springframework.data.elasticsearch.annotations.FieldType;
import org.springframework.data.elasticsearch.annotations.InnerField;
import org.springframework.data.elasticsearch.annotations.MultiField;

import static com.mos.search.model.doc.SearchIndexConstants.IK_INDEX_ANALYZER;
import static com.mos.search.model.doc.SearchIndexConstants.IK_SEARCH_ANALYZER;
import static com.mos.search.model.doc.SearchIndexConstants.USER_INDEX_ALIAS;

/**
 * Elasticsearch 用户搜索文档（索引使用 ik_max_word、查询使用 ik_smart，指向别名 mos_user）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(indexName = USER_INDEX_ALIAS, createIndex = false)
public class UserDoc {

    @Id
    private Long id;

    @MultiField(
            mainField = @Field(type = FieldType.Text, analyzer = IK_INDEX_ANALYZER, searchAnalyzer = IK_SEARCH_ANALYZER),
            otherFields = @InnerField(suffix = "keyword", type = FieldType.Keyword)
    )
    private String nickname;

    @Field(type = FieldType.Keyword, index = false)
    private String avatar;

    @Field(type = FieldType.Text, analyzer = IK_INDEX_ANALYZER, searchAnalyzer = IK_SEARCH_ANALYZER)
    private String description;

    @Field(type = FieldType.Long)
    private Long followers;

    @Field(type = FieldType.Long)
    private Long videoCount;
}
