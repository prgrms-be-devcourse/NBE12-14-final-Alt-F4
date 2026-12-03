export type LoginRequest = { email: string; password: string };

// 비밀번호: 8~64자, 영문·숫자·특수문자 각 1개 이상 / 닉네임: 한글·영문·숫자 2~20자 (nickname.ts)
export type SignupRequest = { email: string; password: string; nickname: string };

export type TokenResponse = { accessToken: string; tokenType: string; expiresIn: number };

// tag: 내 회원 태그 (다른 사람이 나를 조율방에 초대할 때 찾는 값, 화면에는 "닉네임#태그")
export type Me = { id: number; email: string | null; nickname: string; tag: string; isAdmin: boolean };
