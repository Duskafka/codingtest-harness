/**
 * 이 기기의 구독 (api.md 4.4 '웹 푸시 구독'). 서버 목록은 구독 주소를 내보내지 않으니, 화면이 '이 기기'를 알려면 등록 응답의 id를
 * 저장해 쓴다. 공용 기기에서 다른 사람의 구독을 내 것으로 보지 않게 누가 등록했는지(userId)도 함께 둔다.
 */
export interface StoredDevice {
  userId: number;
  subscriptionId: number;
}

export const THIS_DEVICE_KEY = 'studybot.pushSubscription';

function isStoredDevice(value: unknown): value is StoredDevice {
  if (typeof value !== 'object' || value === null) {
    return false;
  }
  const record = value as Record<string, unknown>;
  return Number.isSafeInteger(record.userId) && Number.isSafeInteger(record.subscriptionId);
}

/** localStorage는 개인 정보 보호 모드 등에서 막힐 수 있다. 그때는 기억하지 못할 뿐 화면은 그대로 쓴다. */
export const thisDevice = {
  read(): StoredDevice | null {
    try {
      const raw = localStorage.getItem(THIS_DEVICE_KEY);
      const parsed = raw === null ? null : (JSON.parse(raw) as unknown);
      return isStoredDevice(parsed) ? { userId: parsed.userId, subscriptionId: parsed.subscriptionId } : null;
    } catch {
      return null;
    }
  },
  save(device: StoredDevice): void {
    try {
      localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify(device));
    } catch {
      // 기억하지 못하면 알림 설정 화면에서 '이 기기'를 표시하지 못할 뿐이다
    }
  },
  clear(): void {
    try {
      localStorage.removeItem(THIS_DEVICE_KEY);
    } catch {
      // 위와 같음
    }
  },
};

/** 이 기기의 구독이 이 사용자의 것인지. 다른 사람이 등록해 둔 것이면 null. */
export function myDevice(userId: number): StoredDevice | null {
  const stored = thisDevice.read();
  return stored?.userId === userId ? stored : null;
}
