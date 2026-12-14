/** 뼈대 (테스트 먼저). 구현은 다음 커밋. */
export interface StoredDevice {
  userId: number;
  subscriptionId: number;
}

export const THIS_DEVICE_KEY = 'studybot.pushSubscription';

export const thisDevice = {
  read(): StoredDevice | null {
    return null;
  },
  save(_device: StoredDevice): void {
    // 뼈대
  },
  clear(): void {
    // 뼈대
  },
};
