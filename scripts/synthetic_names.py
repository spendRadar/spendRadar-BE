"""Display names for synthetic transactions; descriptions remain stable seed identifiers."""
import hashlib

NAMES = {
 'FOOD': ['김밥천국 · 식사', '한솥도시락', '본죽 · 식사', '홍콩반점 · 식사', '맘스터치', '서브웨이', '이디야커피', '메가MGC커피', '스타벅스', '파리바게뜨'],
 'TRANSPORT': ['티머니 · 대중교통', '카카오T · 택시', '코레일 · 기차', 'GS칼텍스 · 주유', '카카오T · 주차'],
 'SHOPPING': ['나이키 · 운동용품', '아디다스 · 운동용품', '데카트론 · 스포츠용품', '무신사 · 의류', '유니클로 · 의류', '올리브영 · 생활용품', '다이소 · 생활용품'],
 'HOUSING': ['이마트 · 주거용품', '오늘의집 · 생활용품', '쿠팡 · 주거용품'],
 'HEALTH': ['새봄의원 · 진료', '온누리약국', '밝은미소치과 · 진료', '연세의원 · 진료'],
 'LEISURE': ['CGV · 영화', '메가박스 · 영화', '교보문고 · 도서', '알라딘 · 도서', '스팀 · 게임'],
 'OTHER': ['우체국 · 배송', 'CU · 기타 구매', 'GS25 · 기타 구매'],
 'INCOME': ['월급 · 급여 입금'],
}

def _display_name(category, description):
    if '월세' in description: return '월세 · 주거비'
    if '통신비' in description: return '통신요금 · 휴대전화'
    if '정기구독' in description: return '정기구독 · 콘텐츠 이용료'
    if '월급' in description: return '월급 · 급여 입금'
    options=NAMES.get(category, ['기타 거래'])
    index=int.from_bytes(hashlib.sha256(description.encode()).digest()[:4], 'big') % len(options)
    return options[index]


def display_name(category, description):
    return _display_name(category, description).split(" · ", 1)[0]
