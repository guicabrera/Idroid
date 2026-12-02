package relay

import "errors"

var (
	errMissingAdminSecret     = errors.New("IDROID_ADMIN_SECRET must be set")
	errMissingPrimaryURL      = errors.New("IDROID_PRIMARY_URL must be set when IDROID_ROLE=replica")
	errInvalidRole            = errors.New("IDROID_ROLE must be primary or replica")
	errUnknownDevice          = errors.New("unknown device")
	errItemNotFound           = errors.New("item not found")
	errPairingCodeInvalid     = errors.New("pairing code invalid or expired")
	errPairingSessionNotFound = errors.New("pairing session not found")
)
