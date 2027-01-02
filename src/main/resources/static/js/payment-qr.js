// The payment QR panel on checkout and appointment booking: the one list of which payment method
// gets which code, and what the line under it says.
//
// Today every method shows the Maribank account's InstaPay code, which the other banks' apps can
// scan. To give a method its own code: put the real image in public/images, add its file name to
// PublicImages.SHOP_FILES (or it will not load) and a negation line to .gitignore, then point the
// method at it in CODES. Never label a code as another bank's account.
(function () {
    var MARIBANK = {
        src: '/images/maribank-qr.png',
        note: 'This code pays our Maribank account. Scan it with GCash, BPI, RCBC or any InstaPay app.'
    };
    // A test site (a panel without data-live="true") is sent a placeholder picture by the server.
    var TEST_NOTE = 'Test site: this picture is a placeholder, not a payment code. Do not send money.';
    var CODES = { GCASH: MARIBANK, MARIBANK: MARIBANK, BPI: MARIBANK, RCBC: MARIBANK };
    var NAMES = { GCASH: 'GCash', MARIBANK: 'Maribank', BPI: 'BPI', RCBC: 'RCBC' };

    // panel holds [data-qr-name], [data-qr-image] and [data-qr-note], and data-live.
    // method is the selected radio's value, or empty when none is selected.
    window.showPaymentQr = function (panel, method) {
        var code = CODES[method];
        panel.hidden = !code;
        if (!code) {
            return;
        }
        panel.querySelector('[data-qr-name]').textContent = NAMES[method];
        panel.querySelector('[data-qr-image]').setAttribute('src', code.src);
        panel.querySelector('[data-qr-note]').textContent = panel.dataset.live === 'true' ? code.note : TEST_NOTE;
    };
})();
