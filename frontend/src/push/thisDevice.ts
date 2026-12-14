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

/**
 * 이 탭이 마지막으로 저장하려다 저장소에 쓰지 못한 값 (CodeRabbit #94). 이번 방문 동안 저장소 값보다 먼저 쓴다. 저장소에
 * 옛 값(이 사용자의 예전 구독이나 다른 사람의 것)이 남아 있어도 방금 등록한 구독을 이 기기로 본다. 저장에 성공하거나,
 * 다른 탭이 저장소에 이 기기 기억을 새로 저장하거나 저장소를 모두 비우면 이 값을 비워 그 뒤로는 저장소 값을 따른다.
 * 그래서 그 뒤 다른 탭이 지운 값을 이 탭이 되살리지 않는다. 이 탭이 저장에 실패하면 저장소의 키를 지우므로(save),
 * 다른 탭이 지우기만 해서는 이벤트가 오지 않는다(없는 키를 지우면 storage 이벤트가 없음).
 */
let unsaved: StoredDevice | null = null;

// storage 이벤트는 다른 탭(같은 출처의 다른 문서)이 저장소를 바꿀 때만 온다. key가 null이면 그 탭이 저장소를 모두 비웠다
if (typeof window !== 'undefined') {
  window.addEventListener('storage', (event) => {
    if (event.key === THIS_DEVICE_KEY || event.key === null) {
      unsaved = null;
    }
  });
}

/**
 * localStorage는 개인 정보 보호 모드 등에서 막힐 수 있다. 그때는 다음 방문에 기억하지 못할 뿐, 이번 방문에서는 위 값으로
 * '이 기기'를 안다.
 */
export const thisDevice = {
  read(): StoredDevice | null {
    if (unsaved !== null) {
      return unsaved;
    }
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
      unsaved = null;
    } catch {
      unsaved = { userId: device.userId, subscriptionId: device.subscriptionId };
      // 저장소에 남은 옛 값은 지운다. 새로고침한 뒤 옛 구독을 이 기기로 보지 않게 한다(새 구독은 '알림 받기'로 다시 찾음)
      try {
        localStorage.removeItem(THIS_DEVICE_KEY);
      } catch {
        // 저장소가 막혀 있으면 지울 것도 없다
      }
    }
  },
  clear(): void {
    unsaved = null;
    try {
      localStorage.removeItem(THIS_DEVICE_KEY);
    } catch {
      // 저장소가 막혀 있으면 지울 것도 없다
    }
  },
};

/** 이 기기의 구독이 이 사용자의 것인지. 다른 사람이 등록해 둔 것이면 null. */
export function myDevice(userId: number): StoredDevice | null {
  const stored = thisDevice.read();
  return stored?.userId === userId ? stored : null;
}
