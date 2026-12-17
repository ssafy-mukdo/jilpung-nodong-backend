package com.ssafy.jilpungnodong.support;

import com.ssafy.jilpungnodong.dto.search.CaseMatch;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;

import java.lang.reflect.Constructor;
import java.time.LocalDate;

import org.springframework.test.util.ReflectionTestUtils;

/**
 * 검색 결과 DTO(FaqMatch, CaseMatch)는 MyBatis 가 필드에 직접 채우는 형태라 생성자가 막혀 있다.
 * 테스트에서는 리플렉션으로 같은 방식으로 값을 채운다.
 */
public final class SearchMatchFixtures {

    private SearchMatchFixtures() {
    }

    public static FaqMatch faq(long faqId, String title, String answer, double similarity) {
        FaqMatch match = instantiate(FaqMatch.class);
        ReflectionTestUtils.setField(match, "faqId", faqId);
        ReflectionTestUtils.setField(match, "sourceKey", "faq-" + faqId);
        ReflectionTestUtils.setField(match, "category", "임금");
        ReflectionTestUtils.setField(match, "title", title);
        ReflectionTestUtils.setField(match, "question", title + " 질문");
        ReflectionTestUtils.setField(match, "answer", answer);
        ReflectionTestUtils.setField(match, "active", true);
        ReflectionTestUtils.setField(match, "similarity", similarity);

        return match;
    }

    public static CaseMatch ruling(long caseId, String title, String answer, double similarity) {
        CaseMatch match = instantiate(CaseMatch.class);
        ReflectionTestUtils.setField(match, "caseId", caseId);
        ReflectionTestUtils.setField(match, "sourceName", "moel-labor-portal-ruling");
        ReflectionTestUtils.setField(match, "sourceKey", "ruling-" + caseId);
        ReflectionTestUtils.setField(match, "title", title);
        ReflectionTestUtils.setField(match, "question", title + " 질의");
        ReflectionTestUtils.setField(match, "answer", answer);
        ReflectionTestUtils.setField(match, "answeredAt", LocalDate.of(2024, 3, 15));
        ReflectionTestUtils.setField(match, "docNo", "근로기준정책과-" + caseId);
        ReflectionTestUtils.setField(match, "active", true);
        ReflectionTestUtils.setField(match, "similarity", similarity);

        return match;
    }

    private static <T> T instantiate(Class<T> type) {
        try {
            Constructor<T> constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
