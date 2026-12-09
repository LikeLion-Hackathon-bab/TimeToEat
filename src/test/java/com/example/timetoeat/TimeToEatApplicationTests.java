package com.example.timetoeat;

import com.example.timetoeat.qa.QaIntegrationSupport;
import org.junit.jupiter.api.Test;

// 통합 시험과 같은 설정(스케줄러·리스너 끔, 스키마 새로 만듦)으로 같은 컨텍스트를 나눠 쓴다(#627).
// 따로 띄우면 이 컨텍스트의 공고 만료 스케줄러가 1분마다 돌며 만료 잠금을 잡아, 다른 시험이 부른 sweep()이 그냥 끝났다
class TimeToEatApplicationTests extends QaIntegrationSupport {

    @Test
    void contextLoads() {
    }

}
