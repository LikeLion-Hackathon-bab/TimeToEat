package com.example.timetoeat.domain.invitation.adap.out.persistence;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * MapStruct 는 생성자가 여럿이면 이름이 "Default" 인 어노테이션이 붙은 생성자를 쓴다.
 * InvitationEntity 의 전체 칸 생성자에 붙인다(마감 열 전의 생성자는 시험 코드용으로 남김).
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.CONSTRUCTOR)
@interface Default {
}
