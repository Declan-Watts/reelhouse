export type RequestStatus =
  | 'Available'
  | 'Requesting'
  | 'Requested'
  | 'ConfirmingCancel'
  | 'Cancelling';

export function isRequestStatusRequested(status: RequestStatus): boolean {
  return status === 'Requested' || status === 'ConfirmingCancel' || status === 'Cancelling';
}

export function isRequestStatusUpdating(status: RequestStatus): boolean {
  return status === 'Requesting' || status === 'Cancelling';
}

export function pressRequestStatus(status: RequestStatus): RequestStatus {
  switch (status) {
    case 'Available':
      return 'Requesting';
    case 'Requested':
      return 'ConfirmingCancel';
    default:
      return status;
  }
}

export function answerCancelRequest(status: RequestStatus, confirm: boolean): RequestStatus {
  if (status !== 'ConfirmingCancel') return status;
  return confirm ? 'Cancelling' : 'Requested';
}

export function finishRequestStatus(status: RequestStatus, success: boolean): RequestStatus {
  switch (status) {
    case 'Requesting':
      return success ? 'Requested' : 'Available';
    case 'Cancelling':
      return success ? 'Available' : 'Requested';
    default:
      return status;
  }
}
