// 회원가입 닉네임 규칙 (백엔드 SignupRequest와 같다)
// 한글(완성형)·영문·숫자만 2~20자. #·공백·특수문자·이모지·한글 자모(ㅋㅋ)는 안 된다
export const NICKNAME_MAX_LENGTH = 20;
const NICKNAME_PATTERN = /^[가-힣A-Za-z0-9]{2,20}$/;

export function isValidNickname(nickname: string): boolean {
  return NICKNAME_PATTERN.test(nickname);
}
