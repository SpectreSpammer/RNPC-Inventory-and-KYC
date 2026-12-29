// Refuses a file that is too big as soon as it is chosen, so nothing typed into the form is lost.
// The server still enforces its own limits; this only saves the user a failed send.
//
//   <input type="file">                       10 MB, the server's limit for any one file
//   <input type="file" data-max-mb="5">       receipts, client photos and repair photos
//   <input type="file" data-own-size-check>   left alone: the page has its own check
//
// One listener on the document, so it also covers forms loaded into a popup after the page. It runs
// in the capture phase so that a page's own "change" code already sees the emptied field.
(function () {
    'use strict';
    if (window.rnUploadLimit) return;
    window.rnUploadLimit = true;

    var DEFAULT_MB = 10;
    var MB = 1024 * 1024;

    document.addEventListener('change', function (event) {
        var input = event.target;
        if (input.type !== 'file' || input.hasAttribute('data-own-size-check')) return;

        var note = input.nextElementSibling;
        if (note && !note.classList.contains('upload-limit-error')) note = null;

        var maxMb = Number(input.getAttribute('data-max-mb')) || DEFAULT_MB;
        var tooBig = Array.prototype.filter.call(input.files || [], function (file) {
            return file.size > maxMb * MB;
        })[0];
        if (!tooBig) {
            if (note) note.remove();
            return;
        }

        input.value = '';
        if (!note) {
            note = document.createElement('div');
            note.className = 'upload-limit-error text-danger small';
            note.setAttribute('role', 'alert');
            input.insertAdjacentElement('afterend', note);
        }
        // Rounded up, so a file just over the limit never reads as equal to it.
        note.textContent = 'That file is ' + (Math.ceil(tooBig.size / MB * 10) / 10) + ' MB and the limit here is '
            + maxMb + ' MB, so it was not attached. Choose a smaller one.';
    }, true);
})();
