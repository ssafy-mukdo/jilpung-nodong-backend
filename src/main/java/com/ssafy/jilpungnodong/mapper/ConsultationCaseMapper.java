package com.ssafy.jilpungnodong.mapper;

import com.ssafy.jilpungnodong.dto.ingest.EmbeddingState;
import com.ssafy.jilpungnodong.dto.search.CaseMatch;
import com.ssafy.jilpungnodong.entity.ConsultationCase;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ConsultationCaseMapper {

    List<EmbeddingState> findEmbeddingStates(
            @Param("sourceName") String sourceName,
            @Param("sourceKeys") List<String> sourceKeys
    );

    /** (source_name, source_key) 가 같은 행이 있으면 갱신한다. active/excluded_reason 은 건드리지 않는다. */
    int upsert(ConsultationCase consultationCase);

    /** 임베딩 입력이 그대로인 행의 본문만 갱신한다. 임베딩 컬럼은 그대로 둔다. 내용이 이미 같아 바꿀 게 없으면 0 을 돌려준다. */
    int updateBody(ConsultationCase consultationCase);

    /** 코사인 거리 순 상위 limit 건. activeOnly=true 이면 active 인 행만 검색한다. */
    List<CaseMatch> search(
            @Param("queryEmbedding") float[] queryEmbedding,
            @Param("limit") int limit,
            @Param("activeOnly") boolean activeOnly
    );
}
