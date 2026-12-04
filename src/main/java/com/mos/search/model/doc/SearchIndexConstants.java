package com.mos.search.model.doc;

/**
 * Elasticsearch 索引别名、物理索引及 IK 分词器常量
 */
public final class SearchIndexConstants {

    public static final String VIDEO_INDEX_ALIAS = "mos_video";
    public static final String VIDEO_INITIAL_INDEX = "mos_video_v1";

    public static final String USER_INDEX_ALIAS = "mos_user";
    public static final String USER_INITIAL_INDEX = "mos_user_v1";

    public static final String IK_INDEX_ANALYZER = "ik_max_word";
    public static final String IK_SEARCH_ANALYZER = "ik_smart";

    private SearchIndexConstants() {
    }
}
